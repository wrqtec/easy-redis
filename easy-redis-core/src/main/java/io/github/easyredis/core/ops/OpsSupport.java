/*
 * Copyright 2026 easy-redis contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.easyredis.core.ops;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.ToLongFunction;

import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import io.lettuce.core.cluster.api.sync.RedisClusterCommands;
import io.lettuce.core.cluster.SlotHash;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.exception.PartialMultiKeyException;
import io.github.easyredis.core.exception.PartialMultiKeyException.KeyOutcome;
import io.github.easyredis.core.exception.BigKeyRejectedException;
import io.github.easyredis.core.exception.TtlRequiredException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.key.KeyMasker;
import io.github.easyredis.core.policy.BigKeyMode;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.RequireTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.serializer.TypeRef;

/**
 * Shared plumbing for the Lettuce operations implementations: key encoding, value
 * (de)serialization, TTL/big-key policy enforcement and cross-slot checks. Package
 * private; subclasses live in this package only.
 *
 * @author Easy Redis contributors
 */
abstract class OpsSupport {

	private static final Logger log = LoggerFactory.getLogger(OpsSupport.class);

	private final String instanceName;

	private final RedisMode mode;

	private final CrossSlotPolicy crossSlotPolicy;

	private final KeyCodec keyCodec;

	private final EasyRedisSerializer serializer;

	private final TtlPolicy ttlPolicy;

	private final BigKeyPolicy bigKeyPolicy;

	private final BigKeyWarningListener bigKeyWarningListener;

	final LettuceCommandExecutor executor;

	OpsSupport(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		this.instanceName = instanceName;
		this.mode = mode;
		this.crossSlotPolicy = crossSlotPolicy;
		this.keyCodec = keyCodec;
		this.serializer = serializer;
		this.ttlPolicy = ttlPolicy;
		this.bigKeyPolicy = bigKeyPolicy;
		this.bigKeyWarningListener = bigKeyWarningListener;
		this.executor = executor;
	}

	String instanceName() {
		return this.instanceName;
	}

	RedisMode mode() {
		return this.mode;
	}

	CrossSlotPolicy crossSlotPolicy() {
		return this.crossSlotPolicy;
	}

	KeyCodec keyCodec() {
		return this.keyCodec;
	}

	EasyRedisSerializer serializer() {
		return this.serializer;
	}

	TtlPolicy ttlPolicy() {
		return this.ttlPolicy;
	}

	BigKeyPolicy bigKeyPolicy() {
		return this.bigKeyPolicy;
	}

	byte[] encodeKey(String logicalKey) {
		this.executor.observeKey(this.keyCodec, logicalKey);
		return this.keyCodec.encode(logicalKey);
	}

	byte[] encodeValue(Object value) {
		return this.serializer.serialize(value);
	}

	/**
	 * Encode internal script protocol arguments without the business-value serializer.
	 */
	byte[][] encodeRawScriptArgs(List<Object> args) {
		byte[][] encoded = new byte[args.size()][];
		for (int index = 0; index < args.size(); index++) {
			Object arg = args.get(index);
			if (arg instanceof byte[]) {
				encoded[index] = ((byte[]) arg).clone();
			}
			else if (arg instanceof String || arg instanceof Number || arg instanceof Boolean
					|| arg instanceof Character) {
				encoded[index] = arg.toString().getBytes(StandardCharsets.UTF_8);
			}
			else {
				throw new IllegalArgumentException(
						"raw script argument " + index + " must be byte[], String, Number, Boolean or Character");
			}
		}
		return encoded;
	}

	<T> T decodeValue(byte[] bytes, Class<T> type) {
		return (bytes != null) ? this.serializer.deserialize(bytes, type) : null;
	}

	<T> T decodeValue(byte[] bytes, TypeRef<T> type) {
		return (bytes != null) ? this.serializer.deserialize(bytes, type.getType()) : null;
	}

	<T> T decodeValue(byte[] bytes, Type type) {
		return (bytes != null) ? this.serializer.deserialize(bytes, type) : null;
	}

	/**
	 * Enforce the require-TTL policy for a write that carries no TTL. REJECT throws; WARN
	 * logs with the masked key only.
	 * @param logicalKey the logical key (masked before any output)
	 * @param operation the operation label
	 */
	void enforceRequireTtl(String logicalKey, String operation) {
		RequireTtlMode mode = this.ttlPolicy.getRequireTtl();
		if (mode == RequireTtlMode.REJECT) {
			throw new TtlRequiredException(this.instanceName, KeyMasker.mask(logicalKey));
		}
		if (mode == RequireTtlMode.WARN && log.isWarnEnabled()) {
			log.warn("[{}] {} writes a key without a TTL (masked key {})", this.instanceName, operation,
					KeyMasker.mask(logicalKey));
		}
	}

	/**
	 * Enforce the big-key byte threshold for a serialized String value.
	 * @param logicalKey the logical key (masked before any output)
	 * @param encoded the serialized value
	 */
	void enforceBigString(String logicalKey, byte[] encoded) {
		long threshold = this.bigKeyPolicy.getStringThresholdBytes();
		if (encoded.length <= threshold) {
			return;
		}
		String maskedKey = KeyMasker.mask(logicalKey);
		if (this.bigKeyPolicy.getMode() == BigKeyMode.REJECT) {
			throw new BigKeyRejectedException(this.instanceName, maskedKey, encoded.length, threshold);
		}
		if (this.bigKeyPolicy.getMode() == BigKeyMode.WARN) {
			this.bigKeyWarningListener.onBigString(this.instanceName, maskedKey, encoded.length, threshold);
		}
	}

	/**
	 * Enforce the collection element-count threshold for a single write call. This checks
	 * the delta submitted in one call; full-collection sampling is the monitor module's
	 * job.
	 * @param logicalKey the logical key (masked before any output)
	 * @param collectionType the collection kind for the listener
	 * @param elementCount the number of elements in this call
	 */
	void enforceBigCollection(String logicalKey, String collectionType, long elementCount) {
		long threshold = this.bigKeyPolicy.getCollectionElementThreshold();
		if (elementCount <= threshold) {
			return;
		}
		String maskedKey = KeyMasker.mask(logicalKey);
		if (this.bigKeyPolicy.getMode() == BigKeyMode.REJECT) {
			throw new BigKeyRejectedException(this.instanceName, maskedKey, collectionType, elementCount, threshold);
		}
		if (this.bigKeyPolicy.getMode() == BigKeyMode.WARN) {
			this.bigKeyWarningListener.onBigCollection(this.instanceName, maskedKey, collectionType, elementCount,
					threshold);
		}
	}

	/**
	 * Enforce same-slot for multi-key commands in cluster mode under
	 * {@link CrossSlotPolicy#STRICT STRICT}.
	 * @param encodedKeys the encoded physical keys
	 */
	void enforceSameSlot(Collection<byte[]> encodedKeys) {
		if (this.mode != RedisMode.CLUSTER || this.crossSlotPolicy != CrossSlotPolicy.STRICT) {
			return;
		}
		Set<Integer> slots = new LinkedHashSet<>();
		for (byte[] key : encodedKeys) {
			slots.add(SlotHash.getSlot(key));
			if (slots.size() > 1) {
				throw new CrossSlotException(this.instanceName, slots, encodedKeys.size());
			}
		}
	}

	/**
	 * Group logical keys by hash slot. In non-cluster modes every key lands in a single
	 * group (slot {@code 0}), preserving iteration order of the input map.
	 * @param logicalToEncoded logical key to encoded key, in caller order
	 * @return slot to logical keys, grouped in first-seen slot order
	 */
	LinkedHashMap<Integer, List<String>> groupKeysBySlot(Map<String, byte[]> logicalToEncoded) {
		LinkedHashMap<Integer, List<String>> groups = new LinkedHashMap<>();
		for (Map.Entry<String, byte[]> entry : logicalToEncoded.entrySet()) {
			int slot = (this.mode == RedisMode.CLUSTER) ? SlotHash.getSlot(entry.getValue()) : 0;
			groups.computeIfAbsent(slot, s -> new ArrayList<>()).add(entry.getKey());
		}
		return groups;
	}

	/**
	 * Execute slot groups sequentially for an explicit cross-slot write. Groups are never
	 * retried and never replayed as a whole: on failure the failed group's keys are
	 * reported {@link KeyOutcome#UNKNOWN UNKNOWN}, every key of later groups
	 * {@link KeyOutcome#NOT_SENT NOT_SENT}, and a {@link PartialMultiKeyException} is
	 * thrown.
	 * @param groups slot groups from {@link #groupKeysBySlot(Map) groupKeysBySlot}
	 * @param execution the per-group write, returning the affected key count
	 * @return the total affected key count
	 */
	long runSlotGroups(LinkedHashMap<Integer, List<String>> groups, ToLongFunction<List<String>> execution) {
		Map<String, KeyOutcome> outcomes = new LinkedHashMap<>();
		long total = 0;
		Iterator<List<String>> iterator = groups.values().iterator();
		while (iterator.hasNext()) {
			List<String> group = iterator.next();
			try {
				total += execution.applyAsLong(group);
				for (String key : group) {
					outcomes.put(key, KeyOutcome.SUCCESS);
				}
			}
			catch (RuntimeException ex) {
				throw partialMultiKey(group, iterator, outcomes, ex);
			}
		}
		return total;
	}

	/**
	 * Asynchronous {@link #runSlotGroups(LinkedHashMap, ToLongFunction)}; groups are
	 * executed strictly in sequence and the future completes exceptionally with a
	 * {@link PartialMultiKeyException} on partial failure.
	 * @param groups slot groups from {@link #groupKeysBySlot(Map) groupKeysBySlot}
	 * @param execution the per-group write
	 * @return a future of the total affected key count
	 */
	CompletableFuture<Long> runSlotGroupsAsync(LinkedHashMap<Integer, List<String>> groups,
			Function<List<String>, CompletionStage<Long>> execution) {
		CompletableFuture<Long> result = new CompletableFuture<>();
		runSlotGroupsAsync(groups.values().iterator(), 0, new LinkedHashMap<>(), execution, result);
		return result;
	}

	private void runSlotGroupsAsync(Iterator<List<String>> iterator, long total, Map<String, KeyOutcome> outcomes,
			Function<List<String>, CompletionStage<Long>> execution, CompletableFuture<Long> result) {
		if (!iterator.hasNext()) {
			result.complete(total);
			return;
		}
		List<String> group = iterator.next();
		final CompletionStage<Long> stage;
		try {
			stage = execution.apply(group);
		}
		catch (RuntimeException ex) {
			result.completeExceptionally(partialMultiKey(group, iterator, outcomes, ex));
			return;
		}
		stage.whenComplete((count, error) -> {
			if (error == null) {
				for (String key : group) {
					outcomes.put(key, KeyOutcome.SUCCESS);
				}
				runSlotGroupsAsync(iterator, total + count, outcomes, execution, result);
				return;
			}
			Throwable cause = (error instanceof CompletionException && error.getCause() != null) ? error.getCause()
					: error;
			result.completeExceptionally(partialMultiKey(group, iterator, outcomes, cause));
		});
	}

	private PartialMultiKeyException partialMultiKey(List<String> failedGroup, Iterator<List<String>> remaining,
			Map<String, KeyOutcome> outcomes, Throwable cause) {
		for (String key : failedGroup) {
			outcomes.put(key, KeyOutcome.UNKNOWN);
		}
		remaining.forEachRemaining(group -> group.forEach(key -> outcomes.put(key, KeyOutcome.NOT_SENT)));
		return new PartialMultiKeyException(this.instanceName, outcomes, cause);
	}

	/**
	 * Resolve the synchronous API of a connection as {@code RedisCommands}. Cluster
	 * connections natively expose {@code RedisAdvancedClusterCommands}, which is not a
	 * subtype of {@code RedisCommands} but implements the same command groups; a
	 * delegation proxy bridges it. Commands that are meaningless on a cluster connection
	 * (transactions) fail fast with {@link UnsupportedOperationException}.
	 * @param connection the connection
	 * @return the synchronous API view
	 */
	static RedisCommands<byte[], byte[]> syncCommands(StatefulConnection<byte[], byte[]> connection) {
		if (connection instanceof StatefulRedisClusterConnection) {
			Object clusterApi = ((StatefulRedisClusterConnection<byte[], byte[]>) connection).sync();
			return delegate(RedisCommands.class, clusterApi);
		}
		return ((StatefulRedisConnection<byte[], byte[]>) connection).sync();
	}

	static RedisClusterCommands<byte[], byte[]> syncClusterCommands(
			StatefulRedisClusterConnection<byte[], byte[]> connection) {
		return connection.sync();
	}

	/**
	 * Resolve the asynchronous API of a connection as {@code RedisAsyncCommands}; see
	 * {@link #syncCommands(StatefulConnection) syncCommands} for the cluster delegation
	 * caveat.
	 * @param connection the connection
	 * @return the asynchronous API view
	 */
	static RedisAsyncCommands<byte[], byte[]> asyncCommands(StatefulConnection<byte[], byte[]> connection) {
		if (connection instanceof StatefulRedisClusterConnection) {
			Object clusterApi = ((StatefulRedisClusterConnection<byte[], byte[]>) connection).async();
			return delegate(RedisAsyncCommands.class, clusterApi);
		}
		return ((StatefulRedisConnection<byte[], byte[]>) connection).async();
	}

	static RedisClusterAsyncCommands<byte[], byte[]> asyncClusterCommands(
			StatefulRedisClusterConnection<byte[], byte[]> connection) {
		return connection.async();
	}

	@SuppressWarnings("unchecked")
	private static <T> T delegate(Class<T> apiInterface, Object clusterApi) {
		return (T) Proxy.newProxyInstance(OpsSupport.class.getClassLoader(), new Class<?>[] { apiInterface },
				new ClusterApiDelegation(apiInterface, clusterApi));
	}

	/**
	 * Build the slow-command detail for a logical key: an opaque {@code hash:<8hex>}
	 * fingerprint. The raw key never appears; the detail only reaches slow-command
	 * events, never metric tags.
	 * @param key logical key, {@code null} for key-less commands
	 * @return the detail string, or {@code null} when no key is involved
	 */
	static String keyDetail(String key) {
		return (key != null) ? KeyMasker.fingerprint("hash", key) : null;
	}

	/**
	 * Build the slow-command detail for a script: an opaque {@code script:<8hex>}
	 * fingerprint of the script name (or source).
	 * @param scriptName script name or source, never {@code null}
	 * @return the detail string
	 */
	static String scriptDetail(String scriptName) {
		return KeyMasker.fingerprint("script", scriptName);
	}

	/**
	 * Delegates every invoked method to the cluster API object by name and parameter
	 * types. Methods the cluster API does not offer (transactions) fail fast.
	 */
	private static final class ClusterApiDelegation implements InvocationHandler {

		private final Class<?> apiInterface;

		private final Object clusterApi;

		ClusterApiDelegation(Class<?> apiInterface, Object clusterApi) {
			this.apiInterface = apiInterface;
			this.clusterApi = clusterApi;
		}

		@Override
		public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
			if (method.getDeclaringClass() == Object.class) {
				return method.invoke(this.clusterApi, args);
			}
			Method target;
			try {
				target = this.clusterApi.getClass().getMethod(method.getName(), method.getParameterTypes());
			}
			catch (NoSuchMethodException ex) {
				throw new UnsupportedOperationException(this.apiInterface.getSimpleName() + "#" + method.getName()
						+ " is not available on a cluster connection; use the documented cluster-safe operation");
			}
			try {
				return target.invoke(this.clusterApi, args);
			}
			catch (InvocationTargetException ex) {
				throw ex.getCause();
			}
		}

	}

}

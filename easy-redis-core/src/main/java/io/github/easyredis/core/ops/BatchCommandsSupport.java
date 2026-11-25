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

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

import io.lettuce.core.SetArgs;
import io.lettuce.core.api.async.RedisAsyncCommands;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.serializer.TypeRef;

/**
 * Shared implementation of the constrained batch command views ({@link PipelineCommands}
 * and {@link TransactionCommands}). Every method encodes the logical key(s) through the
 * single {@code KeyCodec}, serializes values with the instance serializer, applies the
 * same write-path policy hooks as the single-command API and delegates the actual
 * buffering to the batch-specific {@link BatchSink}.
 *
 * @param <H> the handle type of the owning batch
 * @author Easy Redis contributors
 */
abstract class BatchCommandsSupport<H> extends OpsSupport {

	private final BatchSink<H> sink;

	BatchCommandsSupport(BatchSink<H> sink, String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy,
			KeyCodec keyCodec, EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
		this.sink = sink;
	}

	/**
	 * Buffer a {@code GET}.
	 * @param key the logical key
	 * @param type the expected value type
	 * @param <T> value type
	 * @return the batch handle
	 */
	public <T> H get(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.sink.enqueue("string.get", encodedKey.length, new byte[][] { encodedKey },
				async -> async.get(encodedKey).thenApply(value -> (value != null) ? decodeValue(value, type) : null));
	}

	/**
	 * Buffer a {@code GET} with a generic value type.
	 * @param key the logical key
	 * @param type the expected value type
	 * @param <T> value type
	 * @return the batch handle
	 */
	public <T> H get(String key, TypeRef<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.sink.enqueue("string.get", encodedKey.length, new byte[][] { encodedKey },
				async -> async.get(encodedKey).thenApply(value -> (value != null) ? decodeValue(value, type) : null));
	}

	/**
	 * Buffer a {@code SET} without an explicit TTL; runs require-ttl and big-key hooks.
	 * @param key the logical key
	 * @param value the value to serialize
	 * @return the batch handle
	 */
	public H set(String key, Object value) {
		enforceRequireTtl(key, "string.set");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		return this.sink.enqueue("string.set", encodedKey.length + encodedValue.length, new byte[][] { encodedKey },
				async -> async.set(encodedKey, encodedValue));
	}

	/**
	 * Buffer a {@code SET} with an explicit TTL.
	 * @param key the logical key
	 * @param value the value to serialize
	 * @param ttl the time-to-live, must be positive
	 * @return the batch handle
	 */
	public H set(String key, Object value, Duration ttl) {
		requirePositiveTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		return this.sink.enqueue("string.set", encodedKey.length + encodedValue.length, new byte[][] { encodedKey },
				async -> async.set(encodedKey, encodedValue, new SetArgs().px(ttl)));
	}

	/**
	 * Buffer a {@code DEL} over one or more keys.
	 * @param keys the logical keys, at least one
	 * @return the batch handle
	 */
	public H delete(String... keys) {
		if (keys == null || keys.length == 0) {
			throw new IllegalArgumentException("at least one key is required");
		}
		List<byte[]> encodedKeys = new ArrayList<>(keys.length);
		long estimatedBytes = 0;
		for (String key : keys) {
			byte[] encodedKey = encodeKey(key);
			encodedKeys.add(encodedKey);
			estimatedBytes += encodedKey.length;
		}
		enforceSameSlot(encodedKeys);
		byte[][] encoded = encodedKeys.toArray(new byte[0][]);
		return this.sink.enqueue("key.delete", estimatedBytes, encoded, async -> async.del(encoded));
	}

	/**
	 * Buffer a {@code PEXPIRE}.
	 * @param key the logical key
	 * @param ttl the time-to-live, must be positive
	 * @return the batch handle
	 */
	public H expire(String key, Duration ttl) {
		requirePositiveTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		return this.sink.enqueue("key.expire", encodedKey.length, new byte[][] { encodedKey },
				async -> async.pexpire(encodedKey, ttl.toMillis()));
	}

	/**
	 * Buffer an {@code INCR}.
	 * @param key the logical key
	 * @return the batch handle
	 */
	public H increment(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.sink.enqueue("string.increment", encodedKey.length, new byte[][] { encodedKey },
				async -> async.incr(encodedKey));
	}

	/**
	 * Buffer an {@code HGETALL}.
	 * @param key the logical key
	 * @param valueType the expected hash value type
	 * @param <T> hash value type
	 * @return the batch handle
	 */
	public <T> H getAll(String key, Class<T> valueType) {
		byte[] encodedKey = encodeKey(key);
		return this.sink.enqueue("hash.getAll", encodedKey.length, new byte[][] { encodedKey },
				async -> async.hgetall(encodedKey).thenApply(map -> decodeHash(map, valueType)));
	}

	/**
	 * Buffer a {@code PING}.
	 * @return the batch handle
	 */
	public H ping() {
		return this.sink.enqueue("ping", 0, new byte[0][], RedisAsyncCommands::ping);
	}

	private <T> Map<String, T> decodeHash(Map<byte[], byte[]> map, Class<T> valueType) {
		Map<String, T> decoded = new LinkedHashMap<>();
		for (Map.Entry<byte[], byte[]> entry : map.entrySet()) {
			decoded.put(LettuceStringOps.decodeUtf8(entry.getKey()), decodeValue(entry.getValue(), valueType));
		}
		return decoded;
	}

	private static void requirePositiveTtl(Duration ttl) {
		if (ttl == null || ttl.isZero() || ttl.isNegative()) {
			throw new IllegalArgumentException("ttl must be a positive duration");
		}
	}

	/**
	 * Batch-specific buffering target: a pipeline with auto-flush disabled or a
	 * transaction between {@code MULTI} and {@code EXEC}.
	 *
	 * @param <H> the handle type of the owning batch
	 */
	interface BatchSink<H> {

		/**
		 * Buffer one command against the exclusive connection of the batch.
		 * @param operation short constant label (no key material), carried into outcomes
		 * and metrics
		 * @param estimatedBytes estimated payload size, charged against the batch byte
		 * budget
		 * @param keys the encoded keys touched by the command (may be empty), used for
		 * cluster routing and slot checks; never mutated by the callee
		 * @param command the command against the async API of the exclusive connection
		 * @param <T> value type
		 * @return the handle identifying this command in the batch result
		 */
		<T> H enqueue(String operation, long estimatedBytes, byte[][] keys,
				Function<RedisAsyncCommands<byte[], byte[]>, CompletionStage<T>> command);

	}

}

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
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import io.lettuce.core.RedisFuture;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.api.sync.RedisCommands;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.hotkey.HotKeyDetector;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.observability.SlowCommandLogger;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.script.ScriptManager;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Shared fakes for the Lettuce ops tests: JDK-proxy connections that record every issued
 * command, a trivial prefix serializer and builders for the package-private executor and
 * ops implementations. No Redis server is involved.
 *
 * @author Easy Redis contributors
 */
final class OpsTestSupport {

	static final String PREFIX = "app:";

	private OpsTestSupport() {
	}

	static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

	static String string(byte[] value) {
		return new String(value, StandardCharsets.UTF_8);
	}

	static KeyCodec codec() {
		return KeyCodec.of(PREFIX, "chan:");
	}

	/**
	 * Serializer stub: {@code "S:" + value} in UTF-8, reversed on deserialize.
	 * @return the stub serializer
	 */
	static EasyRedisSerializer stubSerializer() {
		return new EasyRedisSerializer() {
			@Override
			public String serializerId() {
				return "stub";
			}

			@Override
			public byte[] serialize(Object obj) {
				return (obj != null) ? bytes("S:" + obj) : null;
			}

			@Override
			@SuppressWarnings("unchecked")
			public <T> T deserialize(byte[] bytes, Type type) {
				String value = string(bytes);
				return (T) (value.startsWith("S:") ? value.substring(2) : value);
			}
		};
	}

	/**
	 * Wrap a value in a {@link RedisFuture} backed by a completed
	 * {@link CompletableFuture}; every interface method delegates to the future.
	 * @param <T> value type
	 * @param value the result
	 * @return a completed future
	 */
	@SuppressWarnings("unchecked")
	static <T> RedisFuture<T> completedFuture(T value) {
		CompletableFuture<T> delegate = CompletableFuture.completedFuture(value);
		return (RedisFuture<T>) Proxy.newProxyInstance(OpsTestSupport.class.getClassLoader(),
				new Class<?>[] { RedisFuture.class }, (proxy, method, args) -> method.invoke(delegate, args));
	}

	/**
	 * Recorded view of one faked server: every sync/async command invoked through the
	 * multiplexed connection is listed in {@link #calls} with its raw arguments in
	 * {@link #callArgs}; commands issued through the blocking pool land in
	 * {@link #blockingCalls}.
	 */
	static final class Harness {

		final List<String> calls = new ArrayList<>();

		final List<Object[]> callArgs = new ArrayList<>();

		final List<String> blockingCalls = new ArrayList<>();

		private final LettuceCommandExecutor executor;

		/**
		 * @param handler computes the canned result for a command name and its raw
		 * lettuce arguments
		 */
		Harness(CommandHandler handler) {
			this(handler, EasyRedisMetrics.noop(), null, null);
		}

		Harness(CommandHandler handler, HotKeyDetector hotKeys) {
			this(handler, EasyRedisMetrics.noop(), null, hotKeys);
		}

		/**
		 * @param handler computes the canned result for a command name and its raw
		 * lettuce arguments
		 * @param metrics metrics facade the executor records through
		 * @param slowLog slow command logger the executor reports to, or {@code null}
		 */
		Harness(CommandHandler handler, EasyRedisMetrics metrics, SlowCommandLogger slowLog) {
			this(handler, metrics, slowLog, null);
		}

		Harness(CommandHandler handler, EasyRedisMetrics metrics, SlowCommandLogger slowLog, HotKeyDetector hotKeys) {
			StatefulRedisConnection<byte[], byte[]> multiplexed = connection((method, args) -> {
				this.calls.add(method);
				this.callArgs.add(args);
				return handler.handle(method, args);
			});
			StatefulRedisConnection<byte[], byte[]> blocking = connection((method, args) -> {
				this.blockingCalls.add(method);
				return handler.handle(method, args);
			});
			BlockingCommandPool pool = new BlockingCommandPool(() -> blocking, 2, "test");
			EasyRedisConnectionFactory factory = factory(multiplexed, pool);
			BackpressureGuard backpressure = new BackpressureGuard(
					CapacitySettings.builder().maxInFlight(16).maxWaitingCallers(16).maxQueuedBytes(1L << 20).build(),
					"test");
			this.executor = new LettuceCommandExecutor(factory, backpressure, new WorkScopeManager("test"),
					RetrySettings.defaults(), Duration.ofSeconds(5), metrics, slowLog, null, null, hotKeys);
		}

		LettuceStringOps stringOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceStringOps("test", mode, crossSlot, codec(), stubSerializer(), ttl,
					BigKeyPolicy.defaults(), new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceAsyncStringOps asyncStringOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceAsyncStringOps("test", mode, crossSlot, codec(), stubSerializer(), ttl,
					BigKeyPolicy.defaults(), new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceHashOps hashOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceHashOps("test", mode, crossSlot, codec(), stubSerializer(), ttl, BigKeyPolicy.defaults(),
					new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceListOps listOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceListOps("test", mode, crossSlot, codec(), stubSerializer(), ttl, BigKeyPolicy.defaults(),
					new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceSetOps setOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceSetOps("test", mode, crossSlot, codec(), stubSerializer(), ttl, BigKeyPolicy.defaults(),
					new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceZSetOps zsetOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceZSetOps("test", mode, crossSlot, codec(), stubSerializer(), ttl, BigKeyPolicy.defaults(),
					new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceGeoOps geoOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceGeoOps("test", mode, crossSlot, codec(), stubSerializer(), ttl, BigKeyPolicy.defaults(),
					new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceHyperLogLogOps hyperLogLogOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceHyperLogLogOps("test", mode, crossSlot, codec(), stubSerializer(), ttl,
					BigKeyPolicy.defaults(), new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceKeyOps keyOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceKeyOps("test", mode, crossSlot, codec(), stubSerializer(), ttl, BigKeyPolicy.defaults(),
					new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceAsyncKeyOps asyncKeyOps(RedisMode mode, CrossSlotPolicy crossSlot, TtlPolicy ttl) {
			return new LettuceAsyncKeyOps("test", mode, crossSlot, codec(), stubSerializer(), ttl,
					BigKeyPolicy.defaults(), new BigKeyWarningListener() {
					}, this.executor);
		}

		LettuceScriptOps scriptOps(RedisMode mode, CrossSlotPolicy crossSlot, ScriptManager scriptManager,
				boolean allowArbitraryEval) {
			return new LettuceScriptOps("test", mode, crossSlot, codec(), stubSerializer(), TtlPolicy.defaults(),
					BigKeyPolicy.defaults(), new BigKeyWarningListener() {
					}, this.executor, scriptManager, allowArbitraryEval);
		}

		LettuceAsyncScriptOps asyncScriptOps(RedisMode mode, CrossSlotPolicy crossSlot, ScriptManager scriptManager,
				boolean allowArbitraryEval) {
			return new LettuceAsyncScriptOps("test", mode, crossSlot, codec(), stubSerializer(), TtlPolicy.defaults(),
					BigKeyPolicy.defaults(), new BigKeyWarningListener() {
					}, this.executor, scriptManager, allowArbitraryEval);
		}

		private static EasyRedisConnectionFactory factory(StatefulRedisConnection<byte[], byte[]> connection,
				BlockingCommandPool pool) {
			return new EasyRedisConnectionFactory() {
				@Override
				public String getInstanceName() {
					return "test";
				}

				@Override
				public RedisMode getMode() {
					return RedisMode.STANDALONE;
				}

				@Override
				public StatefulConnection<byte[], byte[]> getConnection() {
					return connection;
				}

				@Override
				public StatefulConnection<byte[], byte[]> getReadConnection() {
					return connection;
				}

				@Override
				public io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
					throw new UnsupportedOperationException();
				}

				@Override
				public BlockingCommandPool getBlockingCommandPool() {
					return pool;
				}

				@Override
				public BlockingCommandPool getPipelinePool() {
					return pool;
				}

				@Override
				public void validate() {
				}

				@Override
				public void close() {
				}
			};
		}

		@SuppressWarnings("unchecked")
		private static StatefulRedisConnection<byte[], byte[]> connection(RecordingHandler handler) {
			InvocationHandler invocationHandler = (proxy, method, args) -> {
				switch (method.getName()) {
					case "sync":
						return Proxy.newProxyInstance(OpsTestSupport.class.getClassLoader(),
								new Class<?>[] { RedisCommands.class }, syncHandler(handler));
					case "async":
						return Proxy.newProxyInstance(OpsTestSupport.class.getClassLoader(),
								new Class<?>[] { RedisAsyncCommands.class }, asyncHandler(handler));
					case "close":
						return null;
					case "isOpen":
						return true;
					case "setTimeout":
						return null;
					case "getTimeout":
						return Duration.ofSeconds(5);
					default:
						throw new UnsupportedOperationException(method.getName());
				}
			};
			return (StatefulRedisConnection<byte[], byte[]>) Proxy.newProxyInstance(
					OpsTestSupport.class.getClassLoader(), new Class<?>[] { StatefulRedisConnection.class },
					invocationHandler);
		}

		private static InvocationHandler syncHandler(RecordingHandler handler) {
			return (proxy, method, args) -> handler.handle(method.getName(), args);
		}

		private static InvocationHandler asyncHandler(RecordingHandler handler) {
			return (proxy, method, args) -> completedFuture(handler.handle(method.getName(), args));
		}

	}

	@FunctionalInterface
	interface CommandHandler {

		Object handle(String method, Object[] args);

	}

	@FunctionalInterface
	private interface RecordingHandler {

		Object handle(String method, Object[] args);

	}

}

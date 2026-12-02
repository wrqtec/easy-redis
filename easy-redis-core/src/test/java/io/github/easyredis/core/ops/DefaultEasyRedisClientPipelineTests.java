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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Client-level tests for the callback-style batch APIs of {@link DefaultEasyRedisClient}:
 * the callback sees a constrained command view, the connection is returned even when the
 * callback throws, and results carry the routing label.
 *
 * @author Easy Redis contributors
 */
class DefaultEasyRedisClientPipelineTests {

	private final List<BlockingCommandPool> pools = new ArrayList<>();

	@AfterEach
	void tearDown() {
		for (BlockingCommandPool pool : this.pools) {
			pool.close();
		}
	}

	@Test
	void pipelineCallbackEncodesKeysAndValuesThroughTheInstanceWiring() {
		AtomicInteger created = new AtomicInteger();
		LettuceRedisPipelineTests.FakeConnection connection = new LettuceRedisPipelineTests.FakeConnection()
			.respond("set", CompletableFuture.completedFuture("OK"));
		BlockingCommandPool pool = poolOf(connection, created);
		DefaultEasyRedisClient client = newClient(pool);

		PipelineResult result = client.pipeline(commands -> commands.set("user:1", "alice"));

		assertThat(result.size()).isEqualTo(1);
		assertThat(result.isFullyResolved()).isTrue();
		assertThat(result.groupByNode()).containsOnlyKeys("redis.internal:6379");
		List<byte[][]> setArgs = connection.argsOf("set");
		assertThat(setArgs).hasSize(1);
		assertThat(setArgs.get(0)[0]).isEqualTo(OpsTestSupport.bytes("app:user:1"));
		assertThat(setArgs.get(0)[1]).isEqualTo(OpsTestSupport.bytes("S:alice"));
	}

	@Test
	void pipelineConnectionIsReleasedWhenTheCallbackThrows() {
		AtomicInteger created = new AtomicInteger();
		LettuceRedisPipelineTests.FakeConnection connection = new LettuceRedisPipelineTests.FakeConnection()
			.respond("ping", CompletableFuture.completedFuture("PONG"));
		BlockingCommandPool pool = poolOf(connection, created);
		DefaultEasyRedisClient client = newClient(pool);

		assertThatThrownBy(() -> client.pipeline(commands -> {
			commands.ping();
			throw new IllegalStateException("boom");
		})).isInstanceOf(IllegalStateException.class);

		// The permit was released and the tainted connection discarded, so the next
		// pipeline borrows a fresh connection instead of deadlocking on the pool.
		PipelineResult result = client.pipeline(PipelineCommands::ping);
		assertThat(result.isFullyResolved()).isTrue();
		assertThat(created.get()).isGreaterThanOrEqualTo(2);
	}

	@Test
	void transactionCallbackFailureSendsNoCommandsAndReleasesAdmission() {
		AtomicInteger created = new AtomicInteger();
		LettuceRedisPipelineTests.FakeConnection connection = new LettuceRedisPipelineTests.FakeConnection()
			.respond("multi", CompletableFuture.completedFuture("OK"))
			.respond("discard", CompletableFuture.completedFuture("OK"))
			.respond("exec", CompletableFuture.completedFuture(UndiscardedTransactionResult.INSTANCE))
			.respond("ping", CompletableFuture.completedFuture("QUEUED"));
		BlockingCommandPool pool = poolOf(connection, created);
		DefaultEasyRedisClient client = newClient(pool);

		assertThatThrownBy(() -> client.transaction(commands -> {
			commands.ping();
			throw new IllegalStateException("boom");
		})).isInstanceOf(IllegalStateException.class);

		assertThat(connection.invocations).isEmpty();
		assertThat(created.get()).isZero();
		MultiResult result = client.transaction(TransactionCommands::ping);
		assertThat(result.isFullyResolved()).isTrue();
		// Only the successful callback acquires a connection and enters MULTI.
		assertThat(created.get()).isEqualTo(1);
	}

	@Test
	void standaloneConfigWithoutClusterSettingsConstructs() {
		// regression: cross-slot resolution used to dereference getCluster()
		// unconditionally, NPE-ing on non-cluster configs
		AtomicInteger created = new AtomicInteger();
		LettuceRedisPipelineTests.FakeConnection connection = new LettuceRedisPipelineTests.FakeConnection();
		BlockingCommandPool pool = poolOf(connection, created);
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("test", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("redis.internal", 6379)))
			.build();
		BackpressureGuard backpressure = new BackpressureGuard(
				CapacitySettings.builder().maxInFlight(64).maxWaitingCallers(64).build(), "test");
		DefaultEasyRedisClient client = new DefaultEasyRedisClient(new FactoryStub(pool), config,
				OpsTestSupport.codec(), OpsTestSupport.stubSerializer(), new WorkScopeManager("test"), backpressure,
				RetrySettings.defaults(), new BigKeyWarningListener() {
				});
		assertThat(client).isNotNull();
	}

	private BlockingCommandPool poolOf(LettuceRedisPipelineTests.FakeConnection first, AtomicInteger created) {
		BlockingCommandPool pool = new BlockingCommandPool(() -> {
			created.incrementAndGet();
			return (created.get() == 1) ? first.proxy : first.respond("multi", CompletableFuture.completedFuture("OK"))
				.respond("ping", CompletableFuture.completedFuture("PONG")).proxy;
		}, 1, "test");
		this.pools.add(pool);
		return pool;
	}

	private DefaultEasyRedisClient newClient(BlockingCommandPool pool) {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("test", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("redis.internal", 6379)))
			.cluster(ClusterSettings.defaults())
			.build();
		BackpressureGuard backpressure = new BackpressureGuard(
				CapacitySettings.builder().maxInFlight(64).maxWaitingCallers(64).build(), "test");
		return new DefaultEasyRedisClient(new FactoryStub(pool), config, OpsTestSupport.codec(),
				OpsTestSupport.stubSerializer(), new WorkScopeManager("test"), backpressure, RetrySettings.defaults(),
				new BigKeyWarningListener() {
				});
	}

	/**
	 * Minimal {@link io.lettuce.core.TransactionResult} that was not discarded.
	 */
	private enum UndiscardedTransactionResult implements io.lettuce.core.TransactionResult {

		INSTANCE;

		@Override
		public boolean wasDiscarded() {
			return false;
		}

		@Override
		public int size() {
			return 0;
		}

		@Override
		public boolean isEmpty() {
			return true;
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T get(int index) {
			throw new UnsupportedOperationException();
		}

		@Override
		public java.util.stream.Stream<Object> stream() {
			return java.util.stream.Stream.empty();
		}

		@Override
		public java.util.Iterator<Object> iterator() {
			return Collections.emptyIterator();
		}

	}

	/**
	 * Minimal factory stub exposing only the pipeline pool.
	 */
	private static final class FactoryStub implements io.github.easyredis.core.transport.EasyRedisConnectionFactory {

		private final BlockingCommandPool pool;

		FactoryStub(BlockingCommandPool pool) {
			this.pool = pool;
		}

		@Override
		public io.lettuce.core.api.StatefulConnection<byte[], byte[]> getConnection() {
			throw new UnsupportedOperationException();
		}

		@Override
		public io.lettuce.core.api.StatefulConnection<byte[], byte[]> getReadConnection() {
			throw new UnsupportedOperationException();
		}

		@Override
		public io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
			// LettucePubSubOps opens its pub/sub connection lazily on first use; a
			// permissive proxy is enough here because these tests never exercise
			// pub/sub behaviour.
			return (io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]>) java.lang.reflect.Proxy
				.newProxyInstance(FactoryStub.class.getClassLoader(),
						new Class<?>[] { io.lettuce.core.pubsub.StatefulRedisPubSubConnection.class },
						(proxy, method, args) -> defaultValue(method.getReturnType()));
		}

		private static Object defaultValue(Class<?> type) {
			if (!type.isPrimitive()) {
				return null;
			}
			if (type == boolean.class) {
				return Boolean.FALSE;
			}
			if (type == void.class) {
				return null;
			}
			if (type == char.class) {
				return '\0';
			}
			return 0;
		}

		@Override
		public BlockingCommandPool getBlockingCommandPool() {
			// DefaultEasyRedisClient binds the blocking-pool gauges at construction; the
			// same pool instance is good enough for these tests.
			return this.pool;
		}

		@Override
		public BlockingCommandPool getPipelinePool() {
			return this.pool;
		}

		@Override
		public void validate() {
		}

		@Override
		public void close() {
		}

		@Override
		public String getInstanceName() {
			return "test";
		}

		@Override
		public RedisMode getMode() {
			return RedisMode.STANDALONE;
		}

	}

}

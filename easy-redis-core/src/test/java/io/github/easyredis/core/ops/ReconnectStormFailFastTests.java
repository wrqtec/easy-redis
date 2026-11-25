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

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.api.StatefulConnection;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.ConnectionAcquisitionException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.retry.RetryMatrix.CommandCategory;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reconnect-storm behaviour at the executor level, without a real Redis: when the
 * connection is down, every command must fail fast with
 * {@link ConnectionAcquisitionException} — exactly one acquisition attempt per command,
 * no retry pile-up, no hidden queueing — and the executor must be fully usable again the
 * moment the connection returns. The factory fake flips between failing and healthy so a
 * leaked backpressure permit or scope reference would deadlock the recovery assertion.
 *
 * @author Easy Redis contributors
 */
class ReconnectStormFailFastTests {

	@Test
	void connectionOutageFailsFastPerCommandWithoutReplayingOrPilingUp() {
		AtomicInteger acquisitions = new AtomicInteger();
		LettuceCommandExecutor executor = executor(new OutageFactory(acquisitions, new AtomicBoolean()));
		for (int i = 0; i < 50; i++) {
			assertThatThrownBy(
					() -> executor.execute("get", CommandCategory.PLAIN_READ, true, 1, (connection) -> "never"))
				.isInstanceOf(ConnectionAcquisitionException.class)
				.hasMessageContaining(EasyRedisErrorCode.CONNECTION_FAILED.code());
		}
		// exactly one connection acquisition per command: the storm neither replays
		// nor piles up behind the failing connection
		assertThat(acquisitions).hasValue(50);
	}

	@Test
	void clientRecoversImmediatelyWhenTheConnectionReturns() {
		AtomicBoolean healthy = new AtomicBoolean();
		LettuceCommandExecutor executor = executor(new OutageFactory(new AtomicInteger(), healthy));
		for (int i = 0; i < 10; i++) {
			assertThatThrownBy(
					() -> executor.execute("get", CommandCategory.PLAIN_READ, true, 1, (connection) -> "never"))
				.isInstanceOf(ConnectionAcquisitionException.class);
		}
		healthy.set(true);
		// the guard holds a single in-flight permit: a leaked permit from the storm
		// would time this call out instead of letting it through
		assertThat(executor.<String>execute("get", CommandCategory.PLAIN_READ, true, 1, (connection) -> "ok"))
			.isEqualTo("ok");
	}

	@Test
	void asyncOutageCompletesExceptionallyAndReleasesPermits() {
		AtomicBoolean healthy = new AtomicBoolean();
		LettuceCommandExecutor executor = executor(new OutageFactory(new AtomicInteger(), healthy));
		for (int i = 0; i < 10; i++) {
			CompletableFuture<String> failed = executor.executeAsync("get", true, 1,
					(connection) -> CompletableFuture.completedFuture("never"));
			assertThatThrownBy(failed::join).hasCauseInstanceOf(ConnectionAcquisitionException.class);
		}
		healthy.set(true);
		assertThat(
				executor.<String>executeAsync("get", true, 1, (connection) -> CompletableFuture.completedFuture("ok"))
					.join())
			.isEqualTo("ok");
	}

	/**
	 * Executor with a single in-flight permit and a short acquire timeout over the given
	 * factory.
	 * @param factory the fake connection factory
	 * @return the executor under test
	 */
	private static LettuceCommandExecutor executor(EasyRedisConnectionFactory factory) {
		BackpressureGuard backpressure = new BackpressureGuard(
				CapacitySettings.builder().maxInFlight(1).maxWaitingCallers(1).maxQueuedBytes(1L << 20).build(),
				"storm");
		return new LettuceCommandExecutor(factory, backpressure, new WorkScopeManager("storm"),
				RetrySettings.defaults(), Duration.ofMillis(200));
	}

	/**
	 * JDK-proxy connection that never answers; command lambdas in this test ignore the
	 * connection entirely.
	 * @return the stub connection
	 */
	@SuppressWarnings("unchecked")
	private static StatefulConnection<byte[], byte[]> stubConnection() {
		return (StatefulConnection<byte[], byte[]>) Proxy.newProxyInstance(
				ReconnectStormFailFastTests.class.getClassLoader(), new Class<?>[] { StatefulConnection.class },
				(proxy, method, args) -> {
					throw new UnsupportedOperationException(method.getName());
				});
	}

	/**
	 * Factory fake whose connection acquisition fails with a lettuce
	 * {@link RedisConnectionException} until flipped healthy.
	 */
	private static final class OutageFactory implements EasyRedisConnectionFactory {

		private final AtomicInteger acquisitions;

		private final AtomicBoolean healthy;

		private final StatefulConnection<byte[], byte[]> healthyConnection = stubConnection();

		private OutageFactory(AtomicInteger acquisitions, AtomicBoolean healthy) {
			this.acquisitions = acquisitions;
			this.healthy = healthy;
		}

		@Override
		public String getInstanceName() {
			return "storm";
		}

		@Override
		public RedisMode getMode() {
			return RedisMode.STANDALONE;
		}

		@Override
		public StatefulConnection<byte[], byte[]> getConnection() {
			return acquire();
		}

		@Override
		public StatefulConnection<byte[], byte[]> getReadConnection() {
			return acquire();
		}

		@Override
		public io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
			throw new UnsupportedOperationException();
		}

		@Override
		public BlockingCommandPool getBlockingCommandPool() {
			throw new UnsupportedOperationException();
		}

		@Override
		public BlockingCommandPool getPipelinePool() {
			throw new UnsupportedOperationException();
		}

		@Override
		public void validate() {
		}

		@Override
		public void close() {
		}

		private StatefulConnection<byte[], byte[]> acquire() {
			this.acquisitions.incrementAndGet();
			if (!this.healthy.get()) {
				throw new RedisConnectionException("simulated outage");
			}
			return this.healthyConnection;
		}

	}

}

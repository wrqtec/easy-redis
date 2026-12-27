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
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.ShutdownSettings;
import io.github.easyredis.core.exception.BackpressureTimeoutException;
import io.github.easyredis.core.exception.ScopeInvalidatedException;
import io.github.easyredis.core.lifecycle.ShutdownReport;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.scope.WorkToken;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Graceful-shutdown drain boundaries of the client facade, over a stub connection factory
 * (no Redis server): new commands are rejected with {@link ScopeInvalidatedException} as
 * soon as close stops admission, an in-progress drain keeps waiting for captured work, a
 * drain timeout force-completes and reports a dirty shutdown, and concurrent close calls
 * share one single-flight shutdown.
 *
 * @author Easy Redis contributors
 */
class DefaultEasyRedisClientShutdownDrainTests {

	@Test
	void closeRejectsNewCommandsAndIsIdempotent() {
		DefaultEasyRedisClient client = newClient(Duration.ofSeconds(30));
		assertThat(client.string().get("k", String.class)).isEqualTo("value");
		client.close();
		assertThat(client.isClosed()).isTrue();
		assertThatThrownBy(() -> client.string().get("k", String.class)).isInstanceOf(ScopeInvalidatedException.class);
		ShutdownReport report = client.shutdownReport();
		assertThat(report).isNotNull();
		assertThat(report.isDrainedCleanly()).isTrue();
		// a repeated close is a no-op and keeps the same report
		client.close();
		assertThat(client.shutdownReport()).isSameAs(report);
	}

	@Test
	void drainWaitsForInFlightWorkWhileNewAdmissionIsRejected() throws Exception {
		DefaultEasyRedisClient client = newClient(Duration.ofSeconds(30));
		assertThat(client.string().get("k", String.class)).isEqualTo("value");
		// simulate work that is still in flight when the shutdown begins
		EasyRedisWorkScope scope = client.openScope();
		WorkToken inFlight = scope.capture();
		AtomicReference<Throwable> closeFailure = new AtomicReference<>();
		Thread closer = new Thread(() -> {
			try {
				client.close();
			}
			catch (Throwable ex) {
				closeFailure.set(ex);
			}
		});
		closer.start();
		// stop-accepting precedes drain: new commands fail fast while drain is blocked
		awaitTrue(() -> isAdmissionRejected(client), Duration.ofSeconds(5), "new commands to be rejected during drain");
		assertThat(closer.isAlive()).as("close must still be draining while work is in flight").isTrue();
		inFlight.close();
		scope.close();
		closer.join(TimeUnit.SECONDS.toMillis(10));
		assertThat(closeFailure.get()).isNull();
		assertThat(client.shutdownReport().isDrainedCleanly()).isTrue();
	}

	@Test
	void drainWaitsForImplicitCommandWork() throws Exception {
		BackpressureGuard backpressure = new BackpressureGuard(
				CapacitySettings.builder().maxInFlight(1).maxWaitingCallers(2).maxQueuedBytes(1024).build(),
				"drain-test");
		DefaultEasyRedisClient client = newClient(Duration.ofSeconds(30), backpressure);
		BackpressureGuard.Permit held = backpressure.acquire(Duration.ofSeconds(1));
		AtomicReference<Throwable> commandFailure = new AtomicReference<>();
		Thread command = new Thread(() -> {
			try {
				assertThat(client.string().get("k", String.class)).isEqualTo("value");
			}
			catch (Throwable ex) {
				commandFailure.set(ex);
			}
		});
		AtomicReference<Throwable> closeFailure = new AtomicReference<>();
		Thread closer = new Thread(() -> {
			try {
				client.close();
			}
			catch (Throwable ex) {
				closeFailure.set(ex);
			}
		});
		try {
			command.start();
			awaitTrue(() -> backpressure.getWaitingCallers() == 1, Duration.ofSeconds(5),
					"the implicit command to hold its scope reference");
			closer.start();
			awaitTrue(() -> isAdmissionRejected(client), Duration.ofSeconds(5),
					"new commands to be rejected during implicit-work drain");
			assertThat(closer.isAlive()).as("close must drain the implicit command scope").isTrue();
		}
		finally {
			held.close();
			command.join(TimeUnit.SECONDS.toMillis(10));
			closer.join(TimeUnit.SECONDS.toMillis(10));
		}
		assertThat(commandFailure.get()).isNull();
		assertThat(closeFailure.get()).isNull();
		assertThat(client.shutdownReport().isDrainedCleanly()).isTrue();
	}

	@Test
	void drainTimeoutForceCompletesAndReportsADirtyShutdown() {
		DefaultEasyRedisClient client = newClient(Duration.ofMillis(150));
		EasyRedisWorkScope scope = client.openScope();
		WorkToken leaked = scope.capture();
		scope.close();
		client.close();
		ShutdownReport report = client.shutdownReport();
		assertThat(report.isDrainedCleanly()).isFalse();
		assertThat(report.getActiveReferencesAtForceTime()).isGreaterThanOrEqualTo(1);
		assertThatThrownBy(() -> client.string().get("k", String.class)).isInstanceOf(ScopeInvalidatedException.class);
		// the leaked token was invalidated by the drain timeout and fails fast
		assertThatThrownBy(() -> leaked.run(() -> {
		})).isInstanceOf(ScopeInvalidatedException.class);
		leaked.close();
	}

	@Test
	void concurrentCloseSharesASingleFlightShutdown() throws Exception {
		DefaultEasyRedisClient client = newClient(Duration.ofSeconds(30));
		int closers = 8;
		CountDownLatch ready = new CountDownLatch(closers);
		CountDownLatch go = new CountDownLatch(1);
		AtomicReference<Throwable> failure = new AtomicReference<>();
		Thread[] threads = new Thread[closers];
		for (int i = 0; i < closers; i++) {
			threads[i] = new Thread(() -> {
				ready.countDown();
				try {
					go.await();
					client.close();
				}
				catch (Throwable ex) {
					failure.compareAndSet(null, ex);
				}
			});
			threads[i].start();
		}
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		go.countDown();
		for (Thread thread : threads) {
			thread.join(TimeUnit.SECONDS.toMillis(10));
		}
		assertThat(failure.get()).isNull();
		assertThat(client.isClosed()).isTrue();
		assertThat(client.shutdownReport()).isNotNull();
		assertThat(client.shutdownReport().isDrainedCleanly()).isTrue();
	}

	/**
	 * Whether a probe command is rejected by the stopped admission.
	 * @param client the client
	 * @return true when the probe was rejected with {@link ScopeInvalidatedException}
	 */
	private static boolean isAdmissionRejected(DefaultEasyRedisClient client) {
		try {
			client.string().get("probe", String.class);
			return false;
		}
		catch (BackpressureTimeoutException ex) {
			// The closer may not have run yet; the probe can still be queued behind the
			// held permit.
			return false;
		}
		catch (ScopeInvalidatedException ex) {
			return true;
		}
	}

	/**
	 * Poll until the condition holds, failing with a clear message at the deadline.
	 * @param condition the condition
	 * @param timeout the bounded wait
	 * @param description label for the failure message
	 */
	private static void awaitTrue(BooleanSupplier condition, Duration timeout, String description) {
		long deadlineNanos = System.nanoTime() + timeout.toNanos();
		while (System.nanoTime() < deadlineNanos) {
			if (condition.getAsBoolean()) {
				return;
			}
			try {
				Thread.sleep(10L);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError("interrupted while waiting for " + description, ex);
			}
		}
		assertThat(condition.getAsBoolean()).as("expected %s within %s", description, timeout).isTrue();
	}

	/**
	 * Client over the stub factory with the given drain timeout.
	 * @param drainTimeout shutdown drain timeout
	 * @return the client
	 */
	private static DefaultEasyRedisClient newClient(Duration drainTimeout) {
		return newClient(drainTimeout, null);
	}

	private static DefaultEasyRedisClient newClient(Duration drainTimeout, BackpressureGuard backpressure) {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("drain-test", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.commandTimeout(Duration.ofSeconds(1))
			.shutdown(ShutdownSettings.builder().drainTimeout(drainTimeout).build())
			.build();
		BackpressureGuard effectiveBackpressure = (backpressure != null) ? backpressure
				: new BackpressureGuard(config.getCapacity(), config.getName());
		return new DefaultEasyRedisClient(new StubFactory(), config, OpsTestSupport.codec(),
				OpsTestSupport.stubSerializer(), new WorkScopeManager(config.getName()), effectiveBackpressure,
				RetrySettings.defaults(), new BigKeyWarningListener() {
				});
	}

	/**
	 * JDK-proxy connection answering {@code GET} with a canned value and {@code SET} with
	 * {@code OK}.
	 * @return the stub connection
	 */
	@SuppressWarnings("unchecked")
	private static io.lettuce.core.api.StatefulConnection<byte[], byte[]> stubConnection() {
		ClassLoader classLoader = DefaultEasyRedisClientShutdownDrainTests.class.getClassLoader();
		return (StatefulRedisConnection<byte[], byte[]>) Proxy.newProxyInstance(classLoader,
				new Class<?>[] { StatefulRedisConnection.class }, (proxy, method, args) -> {
					if ("sync".equals(method.getName())) {
						return Proxy.newProxyInstance(classLoader, new Class<?>[] { RedisCommands.class },
								(commands, commandMethod, commandArgs) -> {
									if ("get".equals(commandMethod.getName())) {
										return OpsTestSupport.bytes("value");
									}
									if ("set".equals(commandMethod.getName())) {
										return "OK";
									}
									throw new UnsupportedOperationException(commandMethod.getName());
								});
					}
					throw new UnsupportedOperationException(method.getName());
				});
	}

	/**
	 * Factory fake that always hands out the stub connection.
	 */
	private static final class StubFactory implements EasyRedisConnectionFactory {

		private final io.lettuce.core.api.StatefulConnection<byte[], byte[]> connection = stubConnection();

		private final BlockingCommandPool blockingPool = new BlockingCommandPool(this::getConnection, 1, "drain-test");

		@Override
		public String getInstanceName() {
			return "drain-test";
		}

		@Override
		public RedisMode getMode() {
			return RedisMode.STANDALONE;
		}

		@Override
		public io.lettuce.core.api.StatefulConnection<byte[], byte[]> getConnection() {
			return this.connection;
		}

		@Override
		public io.lettuce.core.api.StatefulConnection<byte[], byte[]> getReadConnection() {
			return this.connection;
		}

		@Override
		public io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
			throw new UnsupportedOperationException();
		}

		@Override
		public BlockingCommandPool getBlockingCommandPool() {
			return this.blockingPool;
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

	}

}

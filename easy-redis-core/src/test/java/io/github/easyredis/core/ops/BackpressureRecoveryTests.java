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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.lettuce.core.api.StatefulConnection;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.BackpressureTimeoutException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.retry.RetryMatrix.CommandCategory;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end backpressure semantics at the executor level: a saturated guard rejects with
 * {@link BackpressureTimeoutException} (ER-BP-002), permits are released when the holding
 * command completes, and the executor recovers to full usability afterwards — no permit
 * leak, no poisoned state. A single-permit guard makes every leak observable: a leaked
 * permit turns the final recovery command into a timeout failure.
 *
 * @author Easy Redis contributors
 */
class BackpressureRecoveryTests {

	@Test
	void saturatedGuardRejectsThenRecoversAfterPermitRelease() throws Exception {
		LettuceCommandExecutor executor = newExecutor();
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicReference<String> heldResult = new AtomicReference<>();
		AtomicReference<Throwable> heldFailure = new AtomicReference<>();
		Thread holder = new Thread(() -> {
			try {
				heldResult.set(executor.execute("hold", CommandCategory.PLAIN_READ, true, 1, (connection) -> {
					entered.countDown();
					awaitQuietly(release);
					return "held";
				}));
			}
			catch (Throwable ex) {
				heldFailure.set(ex);
			}
		});
		holder.start();
		// the holder owns the only in-flight permit before we attempt the next command
		assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThatThrownBy(() -> executor.execute("get", CommandCategory.PLAIN_READ, true, 1, (connection) -> "late"))
			.isInstanceOf(BackpressureTimeoutException.class)
			.hasMessageContaining(EasyRedisErrorCode.BACKPRESSURE_WAIT_TIMEOUT.code());
		release.countDown();
		holder.join(TimeUnit.SECONDS.toMillis(5));
		assertThat(heldFailure.get()).isNull();
		assertThat(heldResult.get()).isEqualTo("held");
		// permits fully released: the executor admits and serves new work again
		for (int i = 0; i < 10; i++) {
			assertThat(
					executor.<String>execute("get", CommandCategory.PLAIN_READ, true, 1, (connection) -> "recovered"))
				.isEqualTo("recovered");
		}
	}

	@Test
	void asyncPermitIsHeldUntilCompletionAndReleasedAfterwards() {
		LettuceCommandExecutor executor = newExecutor();
		CompletableFuture<String> gate = new CompletableFuture<>();
		// async admission is synchronous: the permit is already held when this returns
		CompletableFuture<String> async = executor.executeAsync("set", false, 1, (connection) -> gate);
		assertThatThrownBy(() -> executor.execute("get", CommandCategory.PLAIN_READ, true, 1, (connection) -> "late"))
			.isInstanceOf(BackpressureTimeoutException.class)
			.hasMessageContaining(EasyRedisErrorCode.BACKPRESSURE_WAIT_TIMEOUT.code());
		gate.complete("async-done");
		assertThat(async.join()).isEqualTo("async-done");
		assertThat(executor.<String>execute("get", CommandCategory.PLAIN_READ, true, 1, (connection) -> "recovered"))
			.isEqualTo("recovered");
	}

	@Test
	void rejectedAsyncAdmissionReleasesItsScopeReference() {
		WorkScopeManager scopeManager = new WorkScopeManager("backpressure-recovery");
		LettuceCommandExecutor executor = newExecutor(scopeManager);
		CompletableFuture<String> gate = new CompletableFuture<>();
		CompletableFuture<String> inFlight = executor.executeAsync("set", false, 1, (connection) -> gate);
		assertThat(scopeManager.activeReferences()).isEqualTo(1);

		CompletableFuture<String> rejected = executor.executeAsync("set", false, 1, (connection) -> gate);

		assertThatThrownBy(rejected::join).hasCauseInstanceOf(BackpressureTimeoutException.class);
		assertThat(scopeManager.activeReferences()).isEqualTo(1);
		gate.complete("done");
		assertThat(inFlight.join()).isEqualTo("done");
		assertThat(scopeManager.activeReferences()).isZero();
	}

	@Test
	void callerCancellationDoesNotReleaseAsyncScopeReference() {
		WorkScopeManager scopeManager = new WorkScopeManager("backpressure-recovery");
		LettuceCommandExecutor executor = newExecutor(scopeManager);
		CompletableFuture<String> gate = new CompletableFuture<>();
		CompletableFuture<String> inFlight = executor.executeAsync("set", false, 1, (connection) -> gate);

		assertThat(inFlight.cancel(true)).isTrue();

		assertThat(inFlight).isNotSameAs(gate);
		assertThat(gate).isNotCancelled();
		assertThat(scopeManager.activeReferences()).isEqualTo(1);
		gate.complete("server-done");
		assertThat(scopeManager.activeReferences()).isZero();
	}

	@Test
	void dispatchErrorReleasesAsyncPermitAndScopeReference() {
		WorkScopeManager scopeManager = new WorkScopeManager("backpressure-recovery");
		LettuceCommandExecutor executor = newExecutor(scopeManager);
		AssertionError failure = new AssertionError("dispatch failed");

		CompletableFuture<String> rejected = executor.executeAsync("set", false, 1, (connection) -> {
			throw failure;
		});

		assertThatThrownBy(rejected::join).hasCause(failure);
		assertThat(scopeManager.activeReferences()).isZero();
		assertThat(
				executor.executeAsync("set", false, 1, (connection) -> CompletableFuture.completedFuture("after-error"))
					.join())
			.isEqualTo("after-error");
	}

	/**
	 * Wait on a latch, restoring the interrupt flag instead of throwing.
	 * @param latch the latch to await
	 */
	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await(10, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	/**
	 * Executor with a single in-flight permit, one waiting caller and a short acquire
	 * timeout over a stub factory that always returns a connection.
	 * @return the executor under test
	 */
	private static LettuceCommandExecutor newExecutor() {
		return newExecutor(new WorkScopeManager("backpressure-recovery"));
	}

	private static LettuceCommandExecutor newExecutor(WorkScopeManager scopeManager) {
		BackpressureGuard backpressure = new BackpressureGuard(
				CapacitySettings.builder().maxInFlight(1).maxWaitingCallers(1).maxQueuedBytes(1L << 20).build(),
				"backpressure-recovery");
		return new LettuceCommandExecutor(new StubFactory(), backpressure, scopeManager, RetrySettings.defaults(),
				Duration.ofMillis(150));
	}

	/**
	 * JDK-proxy connection that never answers; command lambdas in this test ignore the
	 * connection entirely.
	 * @return the stub connection
	 */
	@SuppressWarnings("unchecked")
	private static StatefulConnection<byte[], byte[]> stubConnection() {
		return (StatefulConnection<byte[], byte[]>) Proxy.newProxyInstance(
				BackpressureRecoveryTests.class.getClassLoader(), new Class<?>[] { StatefulConnection.class },
				(proxy, method, args) -> {
					throw new UnsupportedOperationException(method.getName());
				});
	}

	/**
	 * Factory fake that always hands out the stub connection.
	 */
	private static final class StubFactory implements EasyRedisConnectionFactory {

		private final StatefulConnection<byte[], byte[]> connection = stubConnection();

		@Override
		public String getInstanceName() {
			return "backpressure-recovery";
		}

		@Override
		public RedisMode getMode() {
			return RedisMode.STANDALONE;
		}

		@Override
		public StatefulConnection<byte[], byte[]> getConnection() {
			return this.connection;
		}

		@Override
		public StatefulConnection<byte[], byte[]> getReadConnection() {
			return this.connection;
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

	}

}

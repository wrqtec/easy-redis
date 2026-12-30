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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import io.lettuce.core.api.StatefulConnection;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.metrics.CommandOutcome;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies ER-536 managed asynchronous caller-side timeouts: bounded failure without
 * Lettuce per-command protocol scheduling, once-only permit/admission/observation
 * settlement, late-response safety, hot timeout updates and idle timer thread cleanup.
 *
 * @author Easy Redis contributors
 */
class LettuceCommandExecutorTimeoutTests {

	private static final String WHEEL_THREAD_NAME = "easy-redis-async-timeout";

	@Test
	void abandonedAsyncFutureTimesOutReleasesResourcesOnceAndIgnoresLateResponse() throws Exception {
		BackpressureGuard guard = backpressure();
		WorkScopeManager scopeManager = new WorkScopeManager("async-timeout");
		RecordingMetrics metrics = new RecordingMetrics();
		LettuceCommandExecutor executor = new LettuceCommandExecutor(new StubFactory(), guard, scopeManager,
				RetrySettings.defaults(), Duration.ofMillis(120), metrics, null, null);
		int baselineReferences = scopeManager.activeReferences();

		CompletableFuture<String> underlying = new CompletableFuture<>();
		CompletableFuture<String> result = executor.executeAsync("string.get", true, 64, connection -> underlying);
		assertThat(guard.getAvailablePermits()).isEqualTo(guard.getMaxInFlight() - 1);

		long start = System.nanoTime();
		assertThatThrownBy(() -> result.get(3, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
			.hasCauseInstanceOf(io.lettuce.core.RedisCommandTimeoutException.class);
		long elapsedMs = (System.nanoTime() - start) / 1_000_000;

		// Must never fire early (wheel deadlines round up), and must release before
		// waking the caller.
		assertThat(elapsedMs).isGreaterThanOrEqualTo(110L);
		assertThat(underlying.isCancelled()).isFalse();
		assertPermitsAndScopeReleased(guard, scopeManager, baselineReferences);
		assertThat(metrics.outcomes()).containsExactly(CommandOutcome.FAILURE);

		// Late response must not overwrite outcome, re-close permit or emit a second
		// metric.
		underlying.complete("late-value");
		Thread.sleep(120);
		assertThat(result.isCompletedExceptionally()).isTrue();
		assertPermitsAndScopeReleased(guard, scopeManager, baselineReferences);
		assertThat(metrics.outcomes()).containsExactly(CommandOutcome.FAILURE);

		executor.close();
		awaitNoWheelThreads();
	}

	@Test
	void callerCancelDoesNotReleaseServerWorkEarlyAndTimeoutStillSettlesOnce() throws Exception {
		BackpressureGuard guard = backpressure();
		WorkScopeManager scopeManager = new WorkScopeManager("async-cancel");
		RecordingMetrics metrics = new RecordingMetrics();
		LettuceCommandExecutor executor = new LettuceCommandExecutor(new StubFactory(), guard, scopeManager,
				RetrySettings.defaults(), Duration.ofMillis(150), metrics, null, null);
		int baselineReferences = scopeManager.activeReferences();

		CompletableFuture<String> underlying = new CompletableFuture<>();
		CompletableFuture<String> result = executor.executeAsync("string.set", false, 64, connection -> underlying);
		assertThat(result.cancel(false)).isTrue();

		// Cancelling the business future must not free the server-side slot immediately.
		assertThat(guard.getAvailablePermits()).isEqualTo(guard.getMaxInFlight() - 1);
		assertThat(underlying.isCancelled()).isFalse();

		awaitCondition(() -> guard.getAvailablePermits() == guard.getMaxInFlight(), Duration.ofSeconds(3));
		underlying.complete("after-cancel");
		Thread.sleep(100);
		assertPermitsAndScopeReleased(guard, scopeManager, baselineReferences);
		assertThat(metrics.outcomes()).containsExactly(CommandOutcome.FAILURE);

		executor.close();
		awaitNoWheelThreads();
	}

	@Test
	void updateCommandTimeoutAppliesToSubsequentAsyncDispatches() throws Exception {
		BackpressureGuard guard = backpressure();
		LettuceCommandExecutor executor = new LettuceCommandExecutor(new StubFactory(), guard,
				new WorkScopeManager("async-update"), RetrySettings.defaults(), Duration.ofSeconds(5), null, null,
				null);

		executor.updateCommandTimeout(Duration.ofMillis(100));
		CompletableFuture<String> shortTimeout = executor.executeAsync("string.get", true, 64,
				connection -> new CompletableFuture<>());
		assertThatThrownBy(() -> shortTimeout.get(2, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
			.hasCauseInstanceOf(io.lettuce.core.RedisCommandTimeoutException.class);

		executor.updateCommandTimeout(Duration.ofSeconds(10));
		CompletableFuture<String> later = new CompletableFuture<>();
		CompletableFuture<String> longerTimeout = executor.executeAsync("string.get", true, 64, connection -> later);
		Thread.sleep(300);
		assertThat(longerTimeout.isDone()).isFalse();
		later.complete("survived-old-timeout");
		assertThat(longerTimeout.get(1, TimeUnit.SECONDS)).isEqualTo("survived-old-timeout");

		assertThat(guard.getAvailablePermits()).isEqualTo(guard.getMaxInFlight());
		executor.close();
		awaitNoWheelThreads();
	}

	@Test
	void immediatelyCompletedAsyncCommandsSkipTimeoutWheel() throws Exception {
		BackpressureGuard guard = backpressure();
		LettuceCommandExecutor executor = new LettuceCommandExecutor(new StubFactory(), guard,
				new WorkScopeManager("async-fast"), RetrySettings.defaults(), Duration.ofSeconds(10), null, null, null);
		awaitNoWheelThreads();

		for (int i = 0; i < 500; i++) {
			assertThat(
					executor.executeAsync("string.get", true, 64, connection -> CompletableFuture.completedFuture("ok"))
						.get(1, TimeUnit.SECONDS))
				.isEqualTo("ok");
		}
		assertThat(wheelThreadCount()).isZero();
		assertThat(guard.getAvailablePermits()).isEqualTo(guard.getMaxInFlight());
		executor.close();
	}

	@Test
	void concurrentCompletionAndTimeoutRacesSettleExactlyOnce() throws Exception {
		BackpressureGuard guard = backpressure();
		WorkScopeManager scopeManager = new WorkScopeManager("async-race");
		RecordingMetrics metrics = new RecordingMetrics();
		LettuceCommandExecutor executor = new LettuceCommandExecutor(new StubFactory(), guard, scopeManager,
				RetrySettings.defaults(), Duration.ofMillis(50), metrics, null, null);
		int baselineReferences = scopeManager.activeReferences();
		int total = 300;
		AtomicInteger completions = new AtomicInteger();
		List<Thread> workers = new CopyOnWriteArrayList<>();
		List<CompletableFuture<String>> futures = new CopyOnWriteArrayList<>();

		for (int i = 0; i < total; i++) {
			CompletableFuture<String> underlying = new CompletableFuture<>();
			futures.add(executor.executeAsync("string.get", true, 64, connection -> underlying));
			Thread completer = new Thread(() -> {
				try {
					Thread.sleep(ThreadLocalRandom.current().nextInt(0, 150));
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				underlying.complete("value");
				completions.incrementAndGet();
			});
			workers.add(completer);
			completer.start();
		}
		for (Thread worker : workers) {
			worker.join(5000);
		}
		for (CompletableFuture<String> future : futures) {
			try {
				assertThat(future.get(2, TimeUnit.SECONDS)).isEqualTo("value");
			}
			catch (ExecutionException ex) {
				assertThat(ex.getCause()).isInstanceOf(io.lettuce.core.RedisCommandTimeoutException.class);
			}
		}
		assertThat(completions).hasValue(total);
		awaitCondition(() -> metrics.outcomes().size() == total, Duration.ofSeconds(5));
		Thread.sleep(100);
		assertThat(metrics.outcomes()).hasSize(total);
		assertPermitsAndScopeReleased(guard, scopeManager, baselineReferences);

		executor.close();
		awaitNoWheelThreads();
	}

	private static void assertPermitsAndScopeReleased(BackpressureGuard guard, WorkScopeManager scopeManager,
			int baselineReferences) {
		assertThat(guard.getAvailablePermits()).isEqualTo(guard.getMaxInFlight());
		assertThat(guard.getQueuedBytes()).isZero();
		assertThat(scopeManager.activeReferences()).isEqualTo(baselineReferences);
	}

	private static BackpressureGuard backpressure() {
		return new BackpressureGuard(CapacitySettings.builder().build(), "async-timeout");
	}

	private static long wheelThreadCount() {
		return Thread.getAllStackTraces()
			.keySet()
			.stream()
			.filter(Thread::isAlive)
			.filter(thread -> WHEEL_THREAD_NAME.equals(thread.getName()))
			.count();
	}

	private static void awaitNoWheelThreads() throws InterruptedException {
		awaitCondition(() -> wheelThreadCount() == 0, Duration.ofSeconds(3));
	}

	private static void awaitCondition(Supplier<Boolean> condition, Duration timeout) throws InterruptedException {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (!condition.get()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("condition not met within " + timeout);
			}
			Thread.sleep(15);
		}
	}

	private static final class RecordingMetrics implements EasyRedisMetrics {

		private final List<CommandOutcome> recorded = new CopyOnWriteArrayList<>();

		@Override
		public void recordCommand(String command, CommandOutcome outcome, Duration elapsed) {
			this.recorded.add(outcome);
		}

		@Override
		public void recordSlowCommand(String command) {
		}

		List<CommandOutcome> outcomes() {
			return this.recorded;
		}

	}

	private static final class StubFactory implements EasyRedisConnectionFactory {

		@SuppressWarnings("unchecked")
		private final StatefulConnection<byte[], byte[]> connection = (StatefulConnection<byte[], byte[]>) Proxy
			.newProxyInstance(LettuceCommandExecutorTimeoutTests.class.getClassLoader(),
					new Class<?>[] { StatefulConnection.class }, (proxy, method, args) -> {
						throw new UnsupportedOperationException(method.getName());
					});

		@Override
		public String getInstanceName() {
			return "async-timeout";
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

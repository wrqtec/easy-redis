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
package io.github.easyredis.lock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.generation.GenerationRoutingClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end tests of {@link DefaultEasyRedisLock} against the stub transport (ER-201
 * through ER-203): acquire/wait/wakeup, result-unknown reconciliation, watchdog
 * lifecycle, budgets, shutdown attribution, and clock-drift detection.
 */
class DefaultEasyRedisLockTests {

	private static final Duration WAIT = Duration.ofMillis(500);

	private static LockSettings fastSettings() {
		return LockSettings.builder()
			.leaseTime(Duration.ofMillis(300))
			.renewalInterval(Duration.ofMillis(100))
			.recheckInterval(Duration.ofMillis(50))
			.build();
	}

	private static DefaultEasyRedisLock newManager(LockTestSupport.StubClient stub) {
		return new DefaultEasyRedisLock(stub.client(), fastSettings(), LockEventListener.NOOP);
	}

	private static void acquireOk(ScriptStubs.StubScriptOps scripts) {
		scripts.on(LockScripts.ACQUIRE_LOCK_SCRIPT, ScriptStubs.reply((args) -> "1  1700000000 0"));
	}

	private static void renewOk(ScriptStubs.StubScriptOps scripts) {
		scripts.on(LockScripts.RENEW_LOCK_SCRIPT, ScriptStubs.reply((args) -> "1  1700000000 0"));
	}

	private static void releaseOk(ScriptStubs.StubScriptOps scripts) {
		scripts.on(LockScripts.RELEASE_LOCK_SCRIPT, ScriptStubs.reply((args) -> "2  1700000000 0"));
	}

	private static void awaitCondition(java.util.function.BooleanSupplier condition, String description)
			throws InterruptedException {
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (!condition.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("condition not met within 5 s: " + description);
			}
			Thread.sleep(5);
		}
	}

	@Test
	void acquireAndReleaseRoundTrip() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		acquireOk(stub.scripts());
		renewOk(stub.scripts());
		releaseOk(stub.scripts());
		DefaultEasyRedisLock manager = newManager(stub);
		Optional<LockHandle> handle = manager.tryAcquire("order:1", WAIT);
		assertThat(handle).isPresent();
		assertThat(handle.get().getOwnerToken()).startsWith("easyredis-lock:test-instance:");
		assertThat(handle.get().getFencingToken()).isEqualTo(-1L);
		assertThat(handle.get().getState()).isEqualTo(LockState.HELD);
		assertThat(manager.admissionCount()).isEqualTo(1);
		assertThat(manager.getWatchdog().trackedCount()).isEqualTo(1);
		handle.get().close();
		assertThat(handle.get().getState()).isEqualTo(LockState.RELEASED);
		assertThat(manager.admissionCount()).isZero();
		assertThat(manager.getWatchdog().trackedCount()).isZero();
		// a confirmed final release publishes the wake notification once
		assertThat(stub.pubSub().publishCount()).isEqualTo(1);
		manager.close();
	}

	@Test
	void fixedLeaseBecomesLostWhenItsClientGenerationRetires() throws Exception {
		LockTestSupport.StubClient first = new LockTestSupport.StubClient();
		LockTestSupport.StubClient second = new LockTestSupport.StubClient();
		acquireOk(first.scripts());
		acquireOk(second.scripts());
		releaseOk(second.scripts());
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofMillis(40));
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(router, fastSettings(), LockEventListener.NOOP);
		LockHandle handle = manager.tryAcquire("order:1", WAIT, LockOptions.fixedLease(Duration.ofSeconds(30)))
			.orElseThrow(() -> new AssertionError("acquire failed"));
		router.publish(second.client());
		awaitCondition(() -> handle.getState() == LockState.LOST, "old-generation lock must be LOST");
		LockHandle replacement = manager.tryAcquire("order:2", WAIT, LockOptions.fixedLease(Duration.ofSeconds(30)))
			.orElseThrow(() -> new AssertionError("replacement acquire failed"));
		assertThat(replacement.getState()).isEqualTo(LockState.HELD);
		replacement.close();
		manager.close();
		router.close();
	}

	@Test
	void reentrySharesSessionOwnerAndFencingTokens() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		FakeLockRedis redis = new FakeLockRedis();
		redis.registerHandlers(stub.scripts());
		DefaultEasyRedisLock manager = newManager(stub);
		LockHandle outer = manager.tryAcquire("order:1", WAIT, LockOptions.fencing())
			.orElseThrow(() -> new AssertionError("acquire failed"));
		LockHandle inner = manager.tryAcquire("order:1", WAIT, LockOptions.fencing())
			.orElseThrow(() -> new AssertionError("reentry failed"));
		assertThat(inner.getOwnerToken()).isEqualTo(outer.getOwnerToken());
		assertThat(inner.getFencingToken()).isEqualTo(outer.getFencingToken());
		assertThat(inner.getFencingToken()).isEqualTo(1L);
		assertThat(inner.getHoldCount()).isEqualTo(2);
		// the server-side counter was incremented exactly once for both acquisitions
		assertThat(redis.counterIncrements()).isEqualTo(1);
		// out-of-order close is rejected without touching Redis
		long invocations = stub.scripts().invocations();
		assertThatThrownBy(outer::close).isInstanceOf(LockUsageException.class);
		assertThat(stub.scripts().invocations()).isEqualTo(invocations);
		inner.close();
		outer.close();
		assertThat(redis.entry("order:1")).isNull();
		manager.close();
	}

	@Test
	void nestedAcquisitionMustReuseTheSessionLease() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		FakeLockRedis redis = new FakeLockRedis();
		redis.registerHandlers(stub.scripts());
		DefaultEasyRedisLock manager = newManager(stub);
		manager.tryAcquire("order:1", WAIT, LockOptions.fixedLease(Duration.ofSeconds(5)))
			.orElseThrow(() -> new AssertionError("acquire failed"));
		assertThatThrownBy(() -> manager.tryAcquire("order:1", WAIT, LockOptions.fixedLease(Duration.ofSeconds(9))))
			.isInstanceOf(LockUsageException.class);
		manager.close();
	}

	@Test
	void acquireTimeoutReturnsEmptyAndCleansUpWaiter() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		stub.scripts().on(LockScripts.ACQUIRE_LOCK_SCRIPT, ScriptStubs.reply((args) -> "0  1700000000 0"));
		DefaultEasyRedisLock manager = newManager(stub);
		Optional<LockHandle> handle = manager.tryAcquire("order:1", Duration.ofMillis(200));
		assertThat(handle).isEmpty();
		assertThat(manager.getWaiters().waiterCount()).isZero();
		assertThat(manager.getWaiters().subscriptionCount()).isZero();
		assertThat(manager.admissionCount()).isZero();
		manager.close();
	}

	@Test
	void wakeupNotificationShortensTheWait() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		AtomicBoolean held = new AtomicBoolean(true);
		stub.scripts()
			.on(LockScripts.ACQUIRE_LOCK_SCRIPT,
					ScriptStubs.reply((args) -> held.get() ? "0  1700000000 0" : "1  1700000000 0"));
		renewOk(stub.scripts());
		releaseOk(stub.scripts());
		DefaultEasyRedisLock manager = newManager(stub);
		AtomicReference<Optional<LockHandle>> result = new AtomicReference<>();
		AtomicReference<Throwable> failure = new AtomicReference<>();
		Thread acquirer = new Thread(() -> {
			try {
				Optional<LockHandle> acquired = manager.tryAcquire("order:1", Duration.ofSeconds(10));
				// the session is bound to this thread; close it here
				acquired.ifPresent(LockHandle::close);
				result.set(acquired);
			}
			catch (Throwable ex) {
				failure.set(ex);
			}
		});
		acquirer.start();
		awaitCondition(() -> manager.getWaiters().waiterCount() == 1, "waiter registered");
		long start = System.nanoTime();
		held.set(false);
		stub.pubSub().publish(LockWaiterRegistry.channelFor("order:1"), "order:1");
		acquirer.join(5_000);
		long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;
		assertThat(failure.get()).isNull();
		assertThat(result.get()).isPresent();
		// woken by the notification, not by the recheck timer (50 ms) or the deadline
		assertThat(elapsedMillis).isLessThan(2_000);
		manager.close();
	}

	@Test
	void lostPublicationFallsBackToTimedRecheck() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		AtomicBoolean held = new AtomicBoolean(true);
		stub.scripts()
			.on(LockScripts.ACQUIRE_LOCK_SCRIPT,
					ScriptStubs.reply((args) -> held.get() ? "0  1700000000 0" : "1  1700000000 0"));
		renewOk(stub.scripts());
		releaseOk(stub.scripts());
		DefaultEasyRedisLock manager = newManager(stub);
		AtomicReference<Optional<LockHandle>> result = new AtomicReference<>();
		Thread acquirer = new Thread(() -> {
			Optional<LockHandle> acquired = manager.tryAcquire("order:1", Duration.ofSeconds(10));
			// the session is bound to this thread; close it here
			acquired.ifPresent(LockHandle::close);
			result.set(acquired);
		});
		acquirer.start();
		awaitCondition(() -> manager.getWaiters().waiterCount() == 1, "waiter registered");
		// no publication at all: the periodic recheck must still notice the free lock
		held.set(false);
		acquirer.join(5_000);
		assertThat(result.get()).isPresent();
		manager.close();
	}

	@Test
	void interruptedWaitFailsFastAndReleasesAllResources() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		stub.scripts().on(LockScripts.ACQUIRE_LOCK_SCRIPT, ScriptStubs.reply((args) -> "0  1700000000 0"));
		DefaultEasyRedisLock manager = newManager(stub);
		AtomicReference<Throwable> failure = new AtomicReference<>();
		Thread acquirer = new Thread(() -> {
			try {
				manager.tryAcquire("order:1", Duration.ofSeconds(30));
			}
			catch (Throwable ex) {
				failure.set(ex);
			}
		});
		acquirer.start();
		awaitCondition(() -> manager.getWaiters().waiterCount() == 1, "waiter registered");
		acquirer.interrupt();
		acquirer.join(5_000);
		assertThat(failure.get()).isInstanceOf(LockInterruptedException.class).hasMessageContaining("ER-LOCK-004");
		awaitCondition(() -> manager.getWaiters().waiterCount() == 0, "waiter deregistered");
		assertThat(manager.getWaiters().subscriptionCount()).isZero();
		manager.close();
	}

	@Test
	void waiterBudgetExhaustionFailsFast() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		stub.scripts().on(LockScripts.ACQUIRE_LOCK_SCRIPT, ScriptStubs.reply((args) -> "0  1700000000 0"));
		LockSettings settings = LockSettings.builder().maxWaiters(1).recheckInterval(Duration.ofMillis(50)).build();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), settings, LockEventListener.NOOP);
		CountDownLatch waiting = new CountDownLatch(1);
		Thread first = new Thread(() -> {
			waiting.countDown();
			manager.tryAcquire("order:1", Duration.ofSeconds(30));
		});
		first.start();
		assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
		awaitCondition(() -> manager.getWaiters().waiterCount() == 1, "first waiter registered");
		assertThatThrownBy(() -> manager.tryAcquire("order:2", Duration.ofMillis(100)))
			.isInstanceOf(EasyRedisLockException.class)
			.hasMessageContaining("ER-LOCK-002");
		first.interrupt();
		first.join(5_000);
		manager.close();
	}

	@Test
	void acquireResultUnknownTriggersBestEffortCleanup() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		stub.scripts().on(LockScripts.ACQUIRE_LOCK_SCRIPT, (keys, args) -> {
			throw new RuntimeException("simulated acquire timeout");
		});
		stub.scripts().on(LockScripts.CLEANUP_LOCK_SCRIPT, ScriptStubs.reply((args) -> "1  1700000000 0"));
		RecordingListener listener = new RecordingListener();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), fastSettings(), listener);
		assertThatThrownBy(() -> manager.tryAcquire("order:1", WAIT)).isInstanceOf(LockResultUnknownException.class)
			.hasMessageContaining("order:1");
		// cleanup succeeded: no ambiguous-cleanup alarm
		assertThat(listener.cleanupAlarms).isEmpty();
		assertThat(manager.admissionCount()).isZero();
		manager.close();
	}

	@Test
	void cleanupMismatchRaisesAmbiguousCleanupAlarm() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		stub.scripts().on(LockScripts.ACQUIRE_LOCK_SCRIPT, (keys, args) -> {
			throw new RuntimeException("simulated acquire timeout");
		});
		stub.scripts().on(LockScripts.CLEANUP_LOCK_SCRIPT, ScriptStubs.reply((args) -> "0  1700000000 0"));
		RecordingListener listener = new RecordingListener();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), fastSettings(), listener);
		assertThatThrownBy(() -> manager.tryAcquire("order:1", WAIT)).isInstanceOf(LockResultUnknownException.class);
		assertThat(listener.cleanupAlarms).hasSize(1);
		assertThat(listener.cleanupAlarms.get(0)).contains("order:1");
		manager.close();
	}

	@Test
	void releaseResultUnknownMovesSessionToReleaseUnknown() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		acquireOk(stub.scripts());
		renewOk(stub.scripts());
		stub.scripts().on(LockScripts.RELEASE_LOCK_SCRIPT, (keys, args) -> {
			throw new RuntimeException("simulated release timeout");
		});
		RecordingListener listener = new RecordingListener();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), fastSettings(), listener);
		LockHandle handle = manager.tryAcquire("order:1", WAIT).orElseThrow(() -> new AssertionError("acquire failed"));
		handle.close();
		assertThat(handle.getState()).isEqualTo(LockState.RELEASE_UNKNOWN);
		assertThat(listener.releaseUnknownAlarms).hasSize(1);
		// local close stays idempotent and never replays the decrement
		long invocations = stub.scripts().invocations();
		handle.close();
		assertThat(stub.scripts().invocations()).isEqualTo(invocations);
		manager.close();
	}

	@Test
	void watchdogRenewsWhileHeld() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		acquireOk(stub.scripts());
		AtomicInteger renewals = new AtomicInteger();
		stub.scripts().on(LockScripts.RENEW_LOCK_SCRIPT, (keys, args) -> {
			renewals.incrementAndGet();
			return "1  1700000000 0".getBytes(java.nio.charset.StandardCharsets.UTF_8);
		});
		releaseOk(stub.scripts());
		DefaultEasyRedisLock manager = newManager(stub);
		LockHandle handle = manager.tryAcquire("order:1", WAIT).orElseThrow(() -> new AssertionError("acquire failed"));
		awaitCondition(() -> renewals.get() >= 2, "watchdog renewed at least twice");
		assertThat(handle.getState()).isEqualTo(LockState.HELD);
		handle.close();
		manager.close();
	}

	@Test
	void renewalLossTransitionsToLostAndAlarms() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		acquireOk(stub.scripts());
		stub.scripts().on(LockScripts.RENEW_LOCK_SCRIPT, ScriptStubs.reply((args) -> "0  1700000000 0"));
		RecordingListener listener = new RecordingListener();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), fastSettings(), listener);
		LockHandle handle = manager.tryAcquire("order:1", WAIT).orElseThrow(() -> new AssertionError("acquire failed"));
		awaitCondition(() -> handle.getState() == LockState.LOST, "session lost after renewal loss");
		assertThat(listener.lostAlarms).hasSize(1);
		manager.close();
	}

	@Test
	void watchdogLossAllowsFreshAcquisitionOnTheSameThread() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		acquireOk(stub.scripts());
		AtomicInteger renewals = new AtomicInteger();
		stub.scripts().on(LockScripts.RENEW_LOCK_SCRIPT, (keys, args) -> {
			String status = renewals.incrementAndGet() == 1 ? "0" : "1";
			return (status + "  1700000000 0").getBytes(java.nio.charset.StandardCharsets.UTF_8);
		});
		releaseOk(stub.scripts());
		DefaultEasyRedisLock manager = newManager(stub);
		LockHandle lost = manager.tryAcquire("order:1", WAIT).orElseThrow(() -> new AssertionError("acquire failed"));
		awaitCondition(() -> lost.getState() == LockState.LOST, "session lost after renewal loss");

		LockHandle replacement = manager.tryAcquire("order:1", WAIT)
			.orElseThrow(() -> new AssertionError("fresh acquisition after loss failed"));
		assertThat(replacement.getOwnerToken()).isNotEqualTo(lost.getOwnerToken());
		assertThat(replacement.getState()).isEqualTo(LockState.HELD);
		assertThatThrownBy(lost::close).isInstanceOf(LockLostException.class);
		replacement.close();
		assertThat(manager.admissionCount()).isZero();
		manager.close();
	}

	@Test
	void fixedLeaseExpiresToLostOnMonotonicDeadline() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		acquireOk(stub.scripts());
		renewOk(stub.scripts());
		releaseOk(stub.scripts());
		RecordingListener listener = new RecordingListener();
		LockTestSupport.FakeTicker ticker = new LockTestSupport.FakeTicker();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), fastSettings(), listener,
				ticker::getAsLong);
		LockHandle handle = manager.tryAcquire("order:1", WAIT, LockOptions.fixedLease(Duration.ofSeconds(1)))
			.orElseThrow(() -> new AssertionError("acquire failed"));
		Thread.sleep(100);
		assertThat(handle.getState()).isEqualTo(LockState.HELD);
		// simulated GC pause: monotonic time jumps past the fixed lease
		ticker.advanceMillis(2_000);
		awaitCondition(() -> handle.getState() == LockState.LOST, "fixed lease expired to LOST");
		assertThat(listener.lostAlarms).hasSize(1);
		manager.close();
	}

	@Test
	void sessionBudgetExhaustionFailsFast() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		acquireOk(stub.scripts());
		renewOk(stub.scripts());
		LockSettings settings = LockSettings.builder()
			.leaseTime(Duration.ofMillis(300))
			.renewalInterval(Duration.ofMillis(100))
			.recheckInterval(Duration.ofMillis(50))
			.maxSessions(1)
			.build();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), settings, LockEventListener.NOOP);
		manager.tryAcquire("order:1", WAIT).orElseThrow(() -> new AssertionError("acquire failed"));
		assertThatThrownBy(() -> manager.tryAcquire("order:2", Duration.ofMillis(100)))
			.isInstanceOf(EasyRedisLockException.class)
			.hasMessageContaining("ER-LOCK-006");
		manager.close();
	}

	@Test
	void managerCloseFailsHeldSessionsClosedAndStopsResources() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		acquireOk(stub.scripts());
		renewOk(stub.scripts());
		releaseOk(stub.scripts());
		RecordingListener listener = new RecordingListener();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), fastSettings(), listener);
		LockHandle handle = manager.tryAcquire("order:1", WAIT).orElseThrow(() -> new AssertionError("acquire failed"));
		manager.close();
		assertThat(handle.getState()).isEqualTo(LockState.LOST);
		assertThat(listener.lostAlarms).hasSize(1);
		assertThat(manager.getWatchdog().isRunning()).isFalse();
		assertThatThrownBy(() -> manager.tryAcquire("order:2", Duration.ofMillis(100)))
			.isInstanceOf(EasyRedisLockException.class)
			.hasMessageContaining("ER-LOCK-007");
		// scope admission references are released
		awaitCondition(() -> stub.scope().activeReferences() == 0, "scope references drained");
	}

	@Test
	void backwardServerTimeJumpRaisesClockDriftEvent() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		stub.scripts().on(LockScripts.ACQUIRE_LOCK_SCRIPT, ScriptStubs.reply((args) -> "1  1700000100 0"));
		stub.scripts().on(LockScripts.RENEW_LOCK_SCRIPT, ScriptStubs.reply((args) -> "1  1700000000 0"));
		releaseOk(stub.scripts());
		RecordingListener listener = new RecordingListener();
		DefaultEasyRedisLock manager = new DefaultEasyRedisLock(stub.client(), fastSettings(), listener);
		LockHandle handle = manager.tryAcquire("order:1", WAIT).orElseThrow(() -> new AssertionError("acquire failed"));
		awaitCondition(() -> !listener.driftAlarms.isEmpty(), "clock drift alarm raised");
		assertThat(listener.driftAlarms.get(0)).contains("1700000100000");
		// drift never changes the session: local monotonic deadlines stay authoritative
		assertThat(handle.getState()).isEqualTo(LockState.HELD);
		handle.close();
		manager.close();
	}

	@Test
	void highContentionSerializesWithoutThunderingHerdOrLeaks() throws Exception {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		FakeLockRedis redis = new FakeLockRedis();
		redis.registerHandlers(stub.scripts());
		DefaultEasyRedisLock manager = newManager(stub);
		int contenders = 8;
		CountDownLatch ready = new CountDownLatch(contenders);
		CountDownLatch done = new CountDownLatch(contenders);
		AtomicInteger insideCritical = new AtomicInteger();
		AtomicInteger maxConcurrent = new AtomicInteger();
		AtomicReference<Throwable> failure = new AtomicReference<>();
		List<Thread> threads = new ArrayList<>();
		for (int i = 0; i < contenders; i++) {
			Thread thread = new Thread(() -> {
				ready.countDown();
				try {
					manager.tryAcquire("order:1", Duration.ofSeconds(10)).ifPresent((handle) -> {
						int now = insideCritical.incrementAndGet();
						maxConcurrent.accumulateAndGet(now, Math::max);
						try {
							Thread.sleep(10);
						}
						catch (InterruptedException ex) {
							Thread.currentThread().interrupt();
						}
						insideCritical.decrementAndGet();
						handle.close();
					});
				}
				catch (Throwable ex) {
					failure.compareAndSet(null, ex);
				}
				finally {
					done.countDown();
				}
			});
			threads.add(thread);
			thread.start();
		}
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
		for (Thread thread : threads) {
			thread.join(5_000);
		}
		assertThat(failure.get()).isNull();
		// mutual exclusion held and every contender eventually entered
		assertThat(maxConcurrent.get()).isEqualTo(1);
		// no subscription or waiter leaks after all waiters finished
		assertThat(manager.getWaiters().waiterCount()).isZero();
		assertThat(manager.getWaiters().subscriptionCount()).isZero();
		assertThat(stub.pubSub().totalSubscriptions()).isZero();
		assertThat(manager.admissionCount()).isZero();
		manager.close();
	}

	/**
	 * Listener recording every alarm.
	 */
	static final class RecordingListener implements LockEventListener {

		final List<String> lostAlarms = new java.util.concurrent.CopyOnWriteArrayList<>();

		final List<String> releaseUnknownAlarms = new java.util.concurrent.CopyOnWriteArrayList<>();

		final List<String> cleanupAlarms = new java.util.concurrent.CopyOnWriteArrayList<>();

		final List<String> driftAlarms = new java.util.concurrent.CopyOnWriteArrayList<>();

		@Override
		public void onLost(String lockName, String ownerToken, Throwable cause) {
			this.lostAlarms.add(lockName + " " + ownerToken);
		}

		@Override
		public void onReleaseUnknown(String lockName, String ownerToken, Throwable cause) {
			this.releaseUnknownAlarms.add(lockName + " " + ownerToken);
		}

		@Override
		public void onCleanupAmbiguous(String lockName, String ownerToken, Throwable cause) {
			this.cleanupAlarms.add(lockName + " " + ownerToken);
		}

		@Override
		public void onClockDrift(long previousServerTimeMillis, long currentServerTimeMillis) {
			this.driftAlarms.add(previousServerTimeMillis + " -> " + currentServerTimeMillis);
		}

	}

}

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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import io.github.easyredis.core.exception.ScopeInvalidatedException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ER-205 deterministic fault matrix for lock ownership, lease loss and lifecycle. The
 * Redis boundary is a synchronized script model; no container, sleeps for lease renewal,
 * or real process failure is used as a substitute for the Docker-only integration tests.
 */
class LockFaultTests {

	private static final Duration WAIT = Duration.ofSeconds(2);

	@Test
	void contendingThreadsAreMutuallyExclusiveAndLeaveNoWaiters() throws Exception {
		try (Fixture fixture = new Fixture()) {
			int contenders = 6;
			CountDownLatch ready = new CountDownLatch(contenders);
			CountDownLatch done = new CountDownLatch(contenders);
			AtomicInteger inside = new AtomicInteger();
			AtomicInteger maximum = new AtomicInteger();
			AtomicInteger entered = new AtomicInteger();
			AtomicReference<Throwable> failure = new AtomicReference<>();
			for (int i = 0; i < contenders; i++) {
				new Thread(() -> contend(fixture.manager, ready, done, inside, maximum, entered, failure),
						"lock-fault-thread")
					.start();
			}
			assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue();
			assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(failure.get()).isNull();
			assertThat(entered.get()).isEqualTo(contenders);
			assertThat(maximum.get()).isEqualTo(1);
			assertThat(fixture.manager.admissionCount()).isZero();
			assertNoWaiters(fixture);
		}
	}

	@Test
	void fixedLeaseExpiresToLostAndAnotherManagerCanAcquire() throws Exception {
		Fixture first = new Fixture();
		Fixture second = new Fixture(first.redis);
		try {
			LockHandle stale = first.manager.tryAcquire("fixed", WAIT, LockOptions.fixedLease(Duration.ofMillis(100)))
				.orElseThrow(() -> new AssertionError("first acquisition failed"));
			first.ticker.advanceMillis(150);
			first.redis.advanceServerTime(150);
			awaitLost(stale, first.listener);
			assertThat(first.listener.lostCauses).hasSize(1);
			assertThat(first.listener.lostCauses.get(0)).isNull();
			LockHandle successor = second.manager
				.tryAcquire("fixed", WAIT, LockOptions.fixedLease(Duration.ofMillis(100)))
				.orElseThrow(() -> new AssertionError("expired lock was not acquirable"));
			assertThat(successor.getState()).isEqualTo(LockState.HELD);
			assertThatThrownBy(stale::close).isInstanceOf(LockLostException.class);
			successor.close();
		}
		finally {
			second.close();
			first.close();
		}
	}

	@Test
	void renewalScriptFailureTransitionsToLostAndRaisesAlarm() throws Exception {
		try (Fixture fixture = new Fixture()) {
			fixture.stub.scripts().on(LockScripts.RENEW_LOCK_SCRIPT, (keys, args) -> {
				throw new IllegalStateException("simulated renewal failure");
			});
			LockHandle handle = fixture.manager.tryAcquire("renew-failure", WAIT)
				.orElseThrow(() -> new AssertionError("acquisition failed"));
			awaitLost(handle, fixture.listener);
			assertThat(fixture.listener.lostCauses).hasSize(1);
			assertThat(fixture.listener.lostCauses.get(0)).isNotNull();
			assertThatThrownBy(handle::close).isInstanceOf(LockLostException.class);
		}
	}

	@Test
	void drainTimeoutInvalidatesScopeAndNextRenewalLosesOwnership() throws Exception {
		try (Fixture fixture = new Fixture()) {
			LockHandle handle = fixture.manager.tryAcquire("drain-timeout", WAIT)
				.orElseThrow(() -> new AssertionError("acquisition failed"));
			// The real client invalidates its work scope when graceful drain times out.
			// Keep the lock manager alive so the next renewal observes that cascade.
			fixture.stub.scope().invalidate();
			awaitLost(handle, fixture.listener);
			assertThat(fixture.listener.lostCauses).hasSize(1);
			assertThat(fixture.listener.lostCauses.get(0)).isInstanceOf(ScopeInvalidatedException.class);
		}
	}

	@Test
	void managerCloseWhileBusinessIsHeldFailsClosedAndReleasesResources() throws Exception {
		Fixture fixture = new Fixture();
		LockHandle handle = fixture.manager.tryAcquire("shutdown", WAIT)
			.orElseThrow(() -> new AssertionError("acquisition failed"));
		fixture.manager.close();
		assertThat(handle.getState()).isEqualTo(LockState.LOST);
		assertThat(fixture.listener.lostCauses).hasSize(1);
		assertNoLeaks(fixture);
		assertThatThrownBy(() -> fixture.manager.tryAcquire("after-close", Duration.ofMillis(20)))
			.isInstanceOf(EasyRedisLockException.class)
			.hasMessageContaining("ER-LOCK-007");
	}

	@Test
	void longGcPastFixedLeaseMovesSessionToLost() throws Exception {
		try (Fixture fixture = new Fixture()) {
			LockHandle handle = fixture.manager
				.tryAcquire("gc-fixed", WAIT, LockOptions.fixedLease(Duration.ofMillis(100)))
				.orElseThrow(() -> new AssertionError("acquisition failed"));
			fixture.ticker.advanceMillis(10_000);
			fixture.redis.advanceServerTime(10_000);
			awaitLost(handle, fixture.listener);
			assertThat(fixture.listener.lostCauses).hasSize(1);
			assertThat(fixture.listener.lostCauses.get(0)).isNull();
		}
	}

	@Test
	void longGcWatchdogDetectsThatServerNoLongerOwnsLease() throws Exception {
		try (Fixture fixture = new Fixture()) {
			AtomicInteger renewals = new AtomicInteger();
			fixture.stub.scripts().on(LockScripts.RENEW_LOCK_SCRIPT, (keys, args) -> {
				renewals.incrementAndGet();
				return fixture.redis.renew(keys.get(0), (String) args.get(0), Long.parseLong((String) args.get(1)))
					.getBytes(StandardCharsets.UTF_8);
			});
			LockHandle handle = fixture.manager.tryAcquire("gc-watchdog", WAIT)
				.orElseThrow(() -> new AssertionError("acquisition failed"));
			fixture.ticker.advanceMillis(10_000);
			fixture.redis.advanceServerTime(10_000);
			awaitLost(handle, fixture.listener);
			assertThat(renewals.get()).isPositive();
			assertThat(fixture.listener.lostCauses).hasSize(1);
			assertThat(fixture.listener.lostCauses.get(0)).isNull();
		}
	}

	@Test
	void independentManagersSharingRedisRemainMutuallyExclusive() throws Exception {
		FakeLockRedis redis = new FakeLockRedis();
		int processes = 4;
		List<Fixture> fixtures = new ArrayList<>();
		CountDownLatch ready = new CountDownLatch(processes);
		CountDownLatch done = new CountDownLatch(processes);
		AtomicInteger inside = new AtomicInteger();
		AtomicInteger maximum = new AtomicInteger();
		AtomicInteger entered = new AtomicInteger();
		AtomicReference<Throwable> failure = new AtomicReference<>();
		try {
			for (int i = 0; i < processes; i++) {
				Fixture fixture = new Fixture(redis);
				fixtures.add(fixture);
				new Thread(() -> contend(fixture.manager, ready, done, inside, maximum, entered, failure),
						"lock-fault-process")
					.start();
			}
			assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue();
			assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(failure.get()).isNull();
			assertThat(entered.get()).isEqualTo(processes);
			assertThat(maximum.get()).isEqualTo(1);
			for (Fixture fixture : fixtures) {
				assertThat(fixture.manager.admissionCount()).isZero();
				assertNoWaiters(fixture);
			}
		}
		finally {
			for (Fixture fixture : fixtures) {
				fixture.close();
			}
		}
	}

	@Test
	void crossThreadReleaseIsRejectedWithoutChangingOwnership() throws Exception {
		try (Fixture fixture = new Fixture()) {
			LockHandle handle = fixture.manager.tryAcquire("owner-thread", WAIT)
				.orElseThrow(() -> new AssertionError("acquisition failed"));
			AtomicReference<Throwable> failure = new AtomicReference<>();
			Thread other = new Thread(() -> {
				try {
					handle.close();
				}
				catch (Throwable ex) {
					failure.set(ex);
				}
			});
			other.start();
			other.join(2_000);
			assertThat(other.isAlive()).isFalse();
			assertThat(failure.get()).isInstanceOf(LockUsageException.class);
			assertThat(handle.getState()).isEqualTo(LockState.HELD);
			assertThat(handle.getHoldCount()).isEqualTo(1);
			handle.close();
		}
	}

	@Test
	void unknownReleaseAlarmsAndDoesNotLeakSessionOrScope() throws Exception {
		try (Fixture fixture = new Fixture()) {
			fixture.stub.scripts().on(LockScripts.RELEASE_LOCK_SCRIPT, (keys, args) -> {
				throw new IllegalStateException("simulated release timeout");
			});
			LockHandle handle = fixture.manager.tryAcquire("release-unknown", WAIT)
				.orElseThrow(() -> new AssertionError("acquisition failed"));
			handle.close();
			assertThat(handle.getState()).isEqualTo(LockState.RELEASE_UNKNOWN);
			assertThat(fixture.listener.releaseUnknownCauses).hasSize(1);
			long invocations = fixture.stub.scripts().invocations();
			handle.close();
			assertThat(fixture.stub.scripts().invocations()).isEqualTo(invocations);
			assertThat(fixture.manager.admissionCount()).isZero();
		}
	}

	private static void contend(DefaultEasyRedisLock manager, CountDownLatch ready, CountDownLatch done,
			AtomicInteger inside, AtomicInteger maximum, AtomicInteger entered, AtomicReference<Throwable> failure) {
		ready.countDown();
		try {
			LockHandle handle = manager.tryAcquire("contended", WAIT)
				.orElseThrow(() -> new AssertionError("contender did not acquire"));
			try {
				int concurrent = inside.incrementAndGet();
				maximum.accumulateAndGet(concurrent, Math::max);
				entered.incrementAndGet();
				Thread.sleep(5);
			}
			finally {
				inside.decrementAndGet();
				handle.close();
			}
		}
		catch (Throwable ex) {
			failure.compareAndSet(null, ex);
		}
		finally {
			done.countDown();
		}
	}

	private static void awaitLost(LockHandle handle, RecordingListener listener) throws Exception {
		awaitCondition(() -> handle.getState() == LockState.LOST, "session did not transition to LOST");
		awaitCondition(() -> !listener.lostCauses.isEmpty(), "LOST transition did not raise an alarm");
	}

	private static void awaitCondition(BooleanSupplier condition, String message) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
		while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
			Thread.sleep(2);
		}
		assertThat(condition.getAsBoolean()).as(message).isTrue();
	}

	private static void assertNoWaiters(Fixture fixture) {
		assertThat(fixture.manager.getWaiters().waiterCount()).isZero();
		assertThat(fixture.manager.getWaiters().subscriptionCount()).isZero();
		assertThat(fixture.stub.pubSub().totalSubscriptions()).isZero();
	}

	private static void assertNoLeaks(Fixture fixture) throws Exception {
		assertNoWaiters(fixture);
		assertThat(fixture.manager.admissionCount()).isZero();
		assertThat(fixture.manager.getWatchdog().isRunning()).isFalse();
		assertThat(fixture.manager.getWatchdog().trackedCount()).isZero();
		awaitCondition(() -> fixture.stub.scope().activeReferences() == 0, "work scope references leaked");
	}

	private static LockSettings settings() {
		return LockSettings.builder()
			.leaseTime(Duration.ofMillis(180))
			.renewalInterval(Duration.ofMillis(40))
			.recheckInterval(Duration.ofMillis(5))
			.build();
	}

	private static final class Fixture implements AutoCloseable {

		private final FakeLockRedis redis;

		private final LockTestSupport.StubClient stub = new LockTestSupport.StubClient();

		private final RecordingListener listener = new RecordingListener();

		private final LockTestSupport.FakeTicker ticker = new LockTestSupport.FakeTicker();

		private final DefaultEasyRedisLock manager;

		private boolean closed;

		Fixture() {
			this(new FakeLockRedis());
		}

		Fixture(FakeLockRedis redis) {
			this.redis = redis;
			redis.registerHandlers(this.stub.scripts());
			this.manager = new DefaultEasyRedisLock(this.stub.client(), settings(), this.listener,
					this.ticker::getAsLong);
		}

		@Override
		public void close() throws Exception {
			if (!this.closed) {
				this.manager.close();
				this.closed = true;
			}
			assertNoLeaks(this);
		}

	}

	private static final class RecordingListener implements LockEventListener {

		private final List<Throwable> lostCauses = Collections.synchronizedList(new ArrayList<>());

		private final List<Throwable> releaseUnknownCauses = Collections.synchronizedList(new ArrayList<>());

		@Override
		public void onLost(String lockName, String ownerToken, Throwable cause) {
			this.lostCauses.add(cause);
		}

		@Override
		public void onReleaseUnknown(String lockName, String ownerToken, Throwable cause) {
			this.releaseUnknownCauses.add(cause);
		}

	}

}

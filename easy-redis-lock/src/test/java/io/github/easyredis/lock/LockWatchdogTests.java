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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link LockWatchdog}: single shared scheduler, cancellation, lost-renewal
 * propagation, fixed-lease expiry, and shutdown attribution (ER-202).
 */
class LockWatchdogTests {

	private final List<LockWatchdog> watchdogs = new ArrayList<>();

	private LockTestSupport.StubClient stubClient;

	private DefaultEasyRedisLock manager;

	@BeforeEach
	void setUp() {
		this.stubClient = new LockTestSupport.StubClient();
		this.manager = new DefaultEasyRedisLock(this.stubClient.client(), LockSettings.defaults(),
				LockEventListener.NOOP);
	}

	@AfterEach
	void tearDown() {
		for (LockWatchdog watchdog : this.watchdogs) {
			watchdog.shutdown();
		}
		this.manager.close();
	}

	private LockWatchdog newWatchdog(long tickMillis) {
		LockWatchdog watchdog = new LockWatchdog("test", tickMillis, System::nanoTime);
		this.watchdogs.add(watchdog);
		return watchdog;
	}

	private LockSession newSession(LockSession.Handler handler, boolean watchdogMode, long leaseMillis) {
		LockSession session = new LockSession(this.manager, handler, "order:1", "token-1", false, watchdogMode,
				leaseMillis, System::nanoTime);
		session.markAcquired(-1L, 0L);
		return session;
	}

	private static void awaitState(LockSession session, LockState state) throws InterruptedException {
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (session.getState() != state) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("session did not reach " + state + "; still " + session.getState());
			}
			Thread.sleep(5);
		}
	}

	private static long watchdogThreadCount() {
		long count = 0;
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			if (thread.getName().matches("easyredis-lock-watchdog-test-\\d+")) {
				count++;
			}
		}
		return count;
	}

	@Test
	void manySessionsAreRenewedByOneScheduler() throws Exception {
		AtomicInteger renewals = new AtomicInteger();
		LockSession.Handler handler = new LockSessionTests.RecordingHandler() {

			@Override
			public void renew(LockSession session) {
				renewals.incrementAndGet();
			}

		};
		LockWatchdog watchdog = newWatchdog(10);
		int sessions = 200;
		for (int i = 0; i < sessions; i++) {
			watchdog.track(newSession(handler, true, 60_000));
		}
		assertThat(watchdog.trackedCount()).isEqualTo(sessions);
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (renewals.get() < sessions && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertThat(renewals.get()).isGreaterThanOrEqualTo(sessions);
		// one scheduler thread serves every session: no per-lock threads
		assertThat(watchdogThreadCount()).isEqualTo(1);
	}

	@Test
	void cancellationStopsRenewals() throws Exception {
		AtomicInteger renewals = new AtomicInteger();
		LockSession.Handler handler = new LockSessionTests.RecordingHandler() {

			@Override
			public void renew(LockSession session) {
				renewals.incrementAndGet();
			}

		};
		LockWatchdog watchdog = newWatchdog(10);
		LockSession session = newSession(handler, true, 60_000);
		watchdog.track(session);
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (renewals.get() == 0 && System.nanoTime() < deadline) {
			Thread.sleep(5);
		}
		watchdog.untrack(session);
		int afterUntrack = renewals.get();
		Thread.sleep(100);
		assertThat(renewals.get()).isEqualTo(afterUntrack);
		assertThat(watchdog.trackedCount()).isZero();
	}

	@Test
	void renewalFailureTransitionsSessionToLost() throws Exception {
		LockSessionTests.RecordingHandler handler = new LockSessionTests.RecordingHandler();
		handler.renewalFailure = new RuntimeException("simulated renewal timeout");
		LockWatchdog watchdog = newWatchdog(10);
		LockSession session = newSession(handler, true, 60_000);
		watchdog.track(session);
		awaitState(session, LockState.LOST);
		assertThat(handler.lostNotifications.get()).isEqualTo(1);
		assertThat(watchdog.trackedCount()).isZero();
	}

	@Test
	void definitiveNotHeldOnRenewalTransitionsSessionToLost() throws Exception {
		LockWatchdog watchdog = newWatchdog(10);
		LockSession session = newSession(this.manager, true, 60_000);
		this.stubClient.scripts().on(LockScripts.RENEW_LOCK_SCRIPT, ScriptStubs.reply((args) -> "0 1700000000 0"));
		watchdog.track(session);
		awaitState(session, LockState.LOST);
		assertThat(watchdog.trackedCount()).isZero();
	}

	@Test
	void fixedLeaseExpiryTransitionsSessionToLostWithoutRenewal() throws Exception {
		LockTestSupport.FakeTicker ticker = new LockTestSupport.FakeTicker();
		LockSessionTests.RecordingHandler handler = new LockSessionTests.RecordingHandler();
		LockWatchdog watchdog = new LockWatchdog("test", 10, ticker::getAsLong);
		this.watchdogs.add(watchdog);
		LockSession session = new LockSession(this.manager, handler, "order:1", "token-1", false, false, 1_000,
				ticker::getAsLong);
		session.markAcquired(-1L, 0L);
		watchdog.track(session);
		Thread.sleep(50);
		assertThat(session.getState()).isEqualTo(LockState.HELD);
		// simulated stall: monotonic time jumps past the deadline
		ticker.advanceMillis(2_000);
		awaitState(session, LockState.LOST);
		assertThat(handler.lostNotifications.get()).isEqualTo(1);
		assertThat(handler.releasedCounts).isEmpty();
	}

	@Test
	void shutdownStopsTheScheduler() throws Exception {
		LockWatchdog watchdog = newWatchdog(10);
		assertThat(watchdog.isRunning()).isTrue();
		watchdog.shutdown();
		assertThat(watchdog.isRunning()).isFalse();
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (watchdogThreadCount() > 0 && System.nanoTime() < deadline) {
			Thread.sleep(5);
		}
		assertThat(watchdogThreadCount()).isZero();
	}

	@Test
	void schedulerThreadIsDaemon() {
		newWatchdog(60_000);
		Thread scheduler = null;
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			if (thread.getName().matches("easyredis-lock-watchdog-test-\\d+")) {
				scheduler = thread;
				break;
			}
		}
		assertThat(scheduler).isNotNull();
		assertThat(scheduler.isDaemon()).isTrue();
	}

}

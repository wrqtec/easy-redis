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

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import io.github.easyredis.core.key.KeyMasker;

/**
 * Bounded shared watchdog (design section 11.1): a single-thread scheduler manages the
 * lease lifecycle of every session of one lock manager — watchdog-mode sessions are
 * renewed at their interval (design default lease/3), fixed-lease sessions are declared
 * {@link LockState#LOST LOST} when their local monotonic deadline passes. No thread is
 * ever created per lock or per session.
 *
 * <p>
 * Thread semantics: {@link #track(LockSession) track} is called from acquiring threads,
 * everything else runs on the single scheduler thread. Cancellation removes the session;
 * a renewal that reports lost ownership or fails moves the session to
 * {@link LockState#LOST LOST} immediately.
 *
 * @author Easy Redis contributors
 */
final class LockWatchdog {

	private static final AtomicInteger THREAD_COUNTER = new AtomicInteger();

	private final ScheduledExecutorService scheduler;

	private final LongSupplier nanoTime;

	private final long tickMillis;

	private final AtomicBoolean running = new AtomicBoolean(true);

	/**
	 * Guarded by itself.
	 */
	private final Map<LockSession, ScheduledFuture<?>> tracked = new HashMap<>();

	LockWatchdog(String instanceName, long tickMillis, LongSupplier nanoTime) {
		this.tickMillis = tickMillis;
		this.nanoTime = nanoTime;
		ThreadFactory threadFactory = (task) -> {
			Thread thread = new Thread(task,
					"easyredis-lock-watchdog-" + instanceName + "-" + THREAD_COUNTER.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		};
		this.scheduler = Executors.newSingleThreadScheduledExecutor(threadFactory);
		this.scheduler.scheduleWithFixedDelay(this::tickSafely, tickMillis, tickMillis, TimeUnit.MILLISECONDS);
	}

	private void tickSafely() {
		try {
			tick();
		}
		catch (RuntimeException ex) {
			// the scheduler thread must survive any session-level failure
		}
	}

	private void tick() {
		if (!this.running.get()) {
			return;
		}
		long now = this.nanoTime.getAsLong();
		Set<LockSession> snapshot;
		synchronized (this.tracked) {
			snapshot = new HashSet<>(this.tracked.keySet());
		}
		for (LockSession session : snapshot) {
			if (session.getState() != LockState.HELD) {
				untrack(session);
				continue;
			}
			if (!session.getHandler().isAdmissionValid(session)) {
				session.transitionToLost(new EasyRedisLockException(LockErrorCode.LOCK_LOST,
						"lock admission was invalidated by client generation retirement"));
				untrack(session);
				continue;
			}
			if (session.isWatchdogMode()) {
				renew(session);
			}
			else if (session.isExpired(now)) {
				session.transitionToLost(null);
				untrack(session);
			}
		}
	}

	private void renew(LockSession session) {
		try {
			session.getHandler().renew(session);
		}
		catch (RuntimeException ex) {
			session.transitionToLost(ex);
			untrack(session);
			return;
		}
		if (session.getState() != LockState.HELD) {
			untrack(session);
		}
	}

	/**
	 * Start tracking a held session.
	 * @param session the session
	 */
	void track(LockSession session) {
		ScheduledFuture<?> future = this.scheduler.schedule(() -> {
		}, session.getLeaseMillis(), TimeUnit.MILLISECONDS);
		synchronized (this.tracked) {
			this.tracked.put(session, future);
		}
	}

	/**
	 * Stop tracking a session and cancel its booked schedule slot.
	 * @param session the session
	 */
	void untrack(LockSession session) {
		ScheduledFuture<?> future;
		synchronized (this.tracked) {
			future = this.tracked.remove(session);
		}
		if (future != null) {
			future.cancel(false);
		}
	}

	/**
	 * Return the number of sessions currently tracked.
	 * @return the tracked session count
	 */
	int trackedCount() {
		synchronized (this.tracked) {
			return this.tracked.size();
		}
	}

	/**
	 * Stop the scheduler. All tracked sessions are left to their own fail-closed handling
	 * by the manager.
	 */
	void shutdown() {
		this.running.set(false);
		this.scheduler.shutdownNow();
	}

	/**
	 * Return whether the scheduler thread is alive; used by resource-limit tests.
	 * @return {@code true} when the scheduler is running
	 */
	boolean isRunning() {
		return this.running.get() && !this.scheduler.isShutdown();
	}

	/**
	 * Sanitized detail for log messages: fingerprints instead of raw lock names.
	 * @param lockName the logical lock name
	 * @return the sanitized detail
	 */
	static String detail(String lockName) {
		return KeyMasker.fingerprint("lock", lockName);
	}

}

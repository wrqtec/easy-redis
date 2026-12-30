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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Per-thread lock acquisition session (design section 11.1). Owns the state machine
 * ({@link LockState}), the reentry stack, and the lease bookkeeping of one logical
 * acquisition; nested handles on the same thread share this session and its owner and
 * fencing tokens.
 *
 * <p>
 * Thread semantics: all mutating operations are synchronized on this session; the session
 * is bound to the acquiring thread and must never be touched from another thread except
 * by the watchdog (renewal, expiry, forced loss), which coordinates through the same
 * monitor.
 *
 * @author Easy Redis contributors
 */
final class LockSession {

	/**
	 * Callbacks the session uses to talk to Redis and report events; implemented by the
	 * owning manager so the session stays free of transport concerns.
	 */
	interface Handler {

		/**
		 * Renew the lease once. Called only for watchdog-mode sessions.
		 * @param session the session to renew
		 */
		void renew(LockSession session);

		/**
		 * Whether the work admission pinning this lock's client generation is still
		 * valid.
		 * @param session the session to check
		 * @return true while the lock may remain held
		 */
		default boolean isAdmissionValid(LockSession session) {
			return true;
		}

		/**
		 * Release one reentry level on the server.
		 * @param session the session
		 * @param expectedCount the count the server must currently hold
		 * @return the release script status ({@link LockScripts#RELEASED_DELETED
		 * RELEASED_DELETED}, {@link LockScripts#RELEASED_STILL_HELD RELEASED_STILL_HELD},
		 * or {@link LockScripts#RESULT_NOT_HELD RESULT_NOT_HELD})
		 */
		int release(LockSession session, int expectedCount);

		/**
		 * Report that the session was lost.
		 * @param session the session
		 * @param cause the cause, or {@code null} for pure lease expiry
		 */
		void notifyLost(LockSession session, Throwable cause);

		/**
		 * Report that a release outcome is unknown.
		 * @param session the session
		 * @param cause the cause, or {@code null} when the server reported an
		 * inconsistent count
		 */
		void notifyReleaseUnknown(LockSession session, Throwable cause);

		/**
		 * Invoked when the session becomes fully released so the manager can drop its
		 * registration and admission reference.
		 * @param session the session
		 */
		void sessionFinished(LockSession session);

	}

	private final DefaultEasyRedisLock manager;

	private final Handler handler;

	private final String lockName;

	private final String ownerToken;

	private final boolean fencingRequested;

	private final long ownerThreadId;

	private final boolean watchdogMode;

	private final long leaseMillis;

	private final LongSupplier nanoTime;

	private final Map<String, LockSession> ownerSessions;

	private final AtomicReference<LockState> state = new AtomicReference<>(LockState.ACQUIRING);

	private final Deque<DefaultLockHandle> handles = new ArrayDeque<>();

	private final AtomicInteger reentryCount = new AtomicInteger();

	private final AtomicLong lastServerTimeMillis = new AtomicLong(-1L);

	private final AtomicBoolean scopeReleased = new AtomicBoolean();

	private volatile long fencingToken = LockScripts.NO_FENCING;

	private volatile long deadlineNanos = Long.MAX_VALUE;

	LockSession(DefaultEasyRedisLock manager, Handler handler, String lockName, String ownerToken,
			boolean fencingRequested, boolean watchdogMode, long leaseMillis, LongSupplier nanoTime) {
		this(manager, handler, lockName, ownerToken, fencingRequested, watchdogMode, leaseMillis, nanoTime, null);
	}

	LockSession(DefaultEasyRedisLock manager, Handler handler, String lockName, String ownerToken,
			boolean fencingRequested, boolean watchdogMode, long leaseMillis, LongSupplier nanoTime,
			Map<String, LockSession> ownerSessions) {
		this.manager = manager;
		this.handler = handler;
		this.lockName = lockName;
		this.ownerToken = ownerToken;
		this.fencingRequested = fencingRequested;
		this.ownerThreadId = Thread.currentThread().getId();
		this.watchdogMode = watchdogMode;
		this.leaseMillis = leaseMillis;
		this.nanoTime = nanoTime;
		this.ownerSessions = ownerSessions;
	}

	/**
	 * Transition ACQUIRING to HELD after the first confirmed acquire and push the
	 * outermost handle.
	 * @param fencingToken the fencing token returned by the acquire script
	 * @param serverTimeMillis the server time observed in the reply
	 */
	void markAcquired(long fencingToken, long serverTimeMillis) {
		long now = this.nanoTime.getAsLong();
		synchronized (this) {
			if (this.state.get() != LockState.ACQUIRING) {
				throw new LockUsageException("session for lock '" + this.lockName + "' left ACQUIRING before use");
			}
			this.fencingToken = fencingToken;
			recordServerTime(serverTimeMillis);
			this.reentryCount.set(1);
			if (!this.watchdogMode) {
				this.deadlineNanos = now + this.leaseMillis * 1_000_000L;
			}
			this.state.set(LockState.HELD);
			this.handles.push(new DefaultLockHandle(this, 1));
		}
	}

	/**
	 * Discard a session whose acquire attempt was definitively rejected by the server.
	 */
	void markNeverHeld() {
		synchronized (this) {
			this.state.set(LockState.RELEASED);
		}
	}

	/**
	 * Reenter on the owning thread: push a new nested handle sharing the session token.
	 * @return the new nested handle
	 */
	synchronized DefaultLockHandle reenter() {
		assertOwningThread();
		LockState current = this.state.get();
		if (current != LockState.HELD) {
			throw new LockLostException("cannot reenter lock '" + this.lockName + "': session is " + current
					+ "; new reentries are forbidden after " + current);
		}
		this.reentryCount.incrementAndGet();
		DefaultLockHandle handle = new DefaultLockHandle(this, this.handles.size() + 1);
		this.handles.push(handle);
		return handle;
	}

	/**
	 * Close one nested handle. Out-of-order closes throw {@link LockUsageException}
	 * without touching Redis.
	 * @param handle the handle being closed
	 */
	void closeHandle(DefaultLockHandle handle) {
		synchronized (this) {
			assertOwningThread();
			if (handle.isClosed()) {
				return;
			}
			if (this.handles.peek() != handle) {
				throw new LockUsageException(
						"nested handles of lock '" + this.lockName + "' must close in LIFO order; expected level "
								+ expectedLevel() + " but got level " + handle.getLevel() + "; Redis was not touched");
			}
			LockState current = this.state.get();
			if (current == LockState.LOST) {
				throw new LockLostException("cannot release lock '" + this.lockName + "': session is LOST");
			}
			if (current != LockState.HELD && current != LockState.RELEASE_UNKNOWN) {
				throw new LockUsageException("cannot release lock '" + this.lockName + "': session is " + current);
			}
			handle.markClosed();
			this.handles.pop();
			int remaining = this.reentryCount.decrementAndGet();
			if (current == LockState.RELEASE_UNKNOWN) {
				// local close stays idempotent after an unknown release outcome; no
				// decrement is ever replayed against the server
				if (remaining == 0) {
					finish();
				}
				return;
			}
			if (remaining > 0) {
				try {
					this.handler.release(this, remaining + 1);
				}
				catch (RuntimeException ex) {
					this.state.set(LockState.RELEASE_UNKNOWN);
					this.handler.notifyReleaseUnknown(this, ex);
				}
			}
			else {
				releaseFully();
				finish();
			}
		}
	}

	private int expectedLevel() {
		DefaultLockHandle top = this.handles.peek();
		return (top != null) ? top.getLevel() : 0;
	}

	/**
	 * Final release (count reaching zero). A confirmed delete moves to RELEASED; an
	 * exception or a count that still reports held moves to RELEASE_UNKNOWN and alarms; a
	 * not-owner answer means the entry already expired, which is reported as lost.
	 */
	private void releaseFully() {
		int status;
		try {
			status = this.handler.release(this, 1);
		}
		catch (RuntimeException ex) {
			this.state.set(LockState.RELEASE_UNKNOWN);
			this.handler.notifyReleaseUnknown(this, ex);
			return;
		}
		if (status == LockScripts.RELEASED_DELETED) {
			this.state.set(LockState.RELEASED);
		}
		else if (status == LockScripts.RELEASED_STILL_HELD) {
			this.state.set(LockState.RELEASE_UNKNOWN);
			this.handler.notifyReleaseUnknown(this, null);
		}
		else {
			this.state.set(LockState.RELEASED);
			this.handler.notifyLost(this, null);
		}
	}

	/**
	 * Remove a nested handle without any Redis interaction; used to roll back a reentry
	 * whose server-side count increment was rejected.
	 * @param handle the handle to roll back
	 */
	synchronized void rollbackHandle(DefaultLockHandle handle) {
		if (!handle.isClosed() && this.handles.peek() == handle) {
			handle.markClosed();
			this.handles.pop();
			this.reentryCount.decrementAndGet();
		}
	}

	/**
	 * Fixed-lease expiry check driven by the local monotonic clock.
	 * @param nowNanos the current {@code nanoTime} reading
	 * @return {@code true} when the session is past its deadline
	 */
	boolean isExpired(long nowNanos) {
		return !this.watchdogMode && this.state.get() == LockState.HELD && nowNanos - this.deadlineNanos >= 0;
	}

	/**
	 * Transition to LOST: cancel bookkeeping, release the admission reference, and notify
	 * the listener. Idempotent.
	 * @param cause the cause, or {@code null} for pure lease expiry
	 */
	void transitionToLost(Throwable cause) {
		boolean fire = false;
		synchronized (this) {
			LockState current = this.state.get();
			if (current == LockState.HELD || current == LockState.ACQUIRING) {
				this.state.set(LockState.LOST);
				releaseScopeReference();
				fire = true;
			}
		}
		if (fire) {
			this.handler.notifyLost(this, cause);
		}
	}

	/**
	 * The last reentry level was closed; release the admission reference and deregister.
	 */
	private void finish() {
		releaseScopeReference();
		this.handler.sessionFinished(this);
	}

	private void releaseScopeReference() {
		if (this.scopeReleased.compareAndSet(false, true)) {
			this.manager.releaseAdmission(this);
		}
	}

	private void assertOwningThread() {
		if (Thread.currentThread().getId() != this.ownerThreadId) {
			throw new LockUsageException("lock session for '" + this.lockName
					+ "' is bound to the acquiring thread; sessions are never inherited across threads");
		}
	}

	/**
	 * Record the server time observed in a script reply.
	 * @param serverTimeMillis the server time in milliseconds
	 */
	void recordServerTime(long serverTimeMillis) {
		if (serverTimeMillis > 0) {
			this.lastServerTimeMillis.set(serverTimeMillis);
		}
	}

	/**
	 * Remove this session from its acquiring thread's registry. The registry is
	 * concurrent because loss may be reported by the watchdog thread, whose own
	 * {@link ThreadLocal} is unrelated to the acquiring thread.
	 */
	void deregisterFromOwner() {
		if (this.ownerSessions != null) {
			this.ownerSessions.remove(this.lockName, this);
		}
	}

	DefaultEasyRedisLock getManager() {
		return this.manager;
	}

	String getLockName() {
		return this.lockName;
	}

	String getOwnerToken() {
		return this.ownerToken;
	}

	boolean isFencingRequested() {
		return this.fencingRequested;
	}

	long getFencingToken() {
		return this.fencingToken;
	}

	boolean isWatchdogMode() {
		return this.watchdogMode;
	}

	long getLeaseMillis() {
		return this.leaseMillis;
	}

	LockState getState() {
		return this.state.get();
	}

	int getHoldCount() {
		return this.reentryCount.get();
	}

	synchronized DefaultLockHandle innermostHandle() {
		return this.handles.peek();
	}

	synchronized List<DefaultLockHandle> openHandles() {
		return new ArrayList<>(this.handles);
	}

	long getLastServerTimeMillis() {
		return this.lastServerTimeMillis.get();
	}

	long getDeadlineNanos() {
		return this.deadlineNanos;
	}

	Handler getHandler() {
		return this.handler;
	}

	/**
	 * Visit each open handle; used by manager close to fail them closed.
	 * @param consumer the visitor
	 */
	synchronized void forEachHandle(Consumer<DefaultLockHandle> consumer) {
		for (DefaultLockHandle handle : this.handles) {
			consumer.accept(handle);
		}
	}

}

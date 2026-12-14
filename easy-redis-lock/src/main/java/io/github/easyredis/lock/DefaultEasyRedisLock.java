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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PubSubMessageListener;
import io.github.easyredis.core.ops.PubSubOverflowPolicy;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkToken;

/**
 * Default {@link EasyRedisLock} implementation (design section 11.1).
 *
 * <p>
 * Structure: per-thread acquisition sessions live in a {@link ThreadLocal} map (never
 * inherited); a single shared {@link LockWatchdog} thread manages all lease lifecycles; a
 * {@link LockWaiterRegistry} shares the instance's single Pub/Sub subscription connection
 * and bounds the number of waiting threads. All Redis access goes through the core
 * {@code ScriptOps} (registered scripts only) and {@code PubSubOps} facades under the
 * manager's long-lived work scope, so shutdown drain accounts for held locks and a drain
 * timeout fails subsequent commands fast (lost sessions).
 *
 * @author Easy Redis contributors
 */
final class DefaultEasyRedisLock implements EasyRedisLock, LockSession.Handler {

	private static final long CLOCK_DRIFT_NOTIFY_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);

	private final EasyRedisClient client;

	private final LockSettings settings;

	private final LockEventListener listener;

	private final LongSupplier nanoTime;

	private final EasyRedisWorkScope rootScope;

	private final LockWatchdog watchdog;

	private final LockWaiterRegistry waiters;

	private final ThreadLocal<Map<String, LockSession>> sessionsByThread = ThreadLocal
		.withInitial(ConcurrentHashMap::new);

	private final Map<LockSession, WorkToken> admissions = new ConcurrentHashMap<>();

	private final AtomicBoolean open = new AtomicBoolean(true);

	private volatile long lastObservedServerTimeMillis = -1L;

	private volatile long lastDriftNotifyNanos;

	DefaultEasyRedisLock(EasyRedisClient client, LockSettings settings, LockEventListener listener) {
		this(client, settings, listener, System::nanoTime);
	}

	DefaultEasyRedisLock(EasyRedisClient client, LockSettings settings, LockEventListener listener,
			LongSupplier nanoTime) {
		this.client = client;
		this.settings = settings;
		this.listener = listener;
		this.nanoTime = nanoTime;
		this.rootScope = client.openScope();
		client.script().register(LockScripts.ACQUIRE);
		client.script().register(LockScripts.RENEW);
		client.script().register(LockScripts.RELEASE);
		client.script().register(LockScripts.CLEANUP);
		long tickMillis = Math.max(1L,
				Math.min(settings.getRenewalInterval().toMillis(), settings.getRecheckInterval().toMillis()) / 2L);
		this.watchdog = new LockWatchdog(client.getInstanceName(), tickMillis, nanoTime);
		this.waiters = new LockWaiterRegistry(settings);
		this.waiters.setSubscriptionFactory(this::subscribeWake);
	}

	@Override
	public Optional<LockHandle> tryAcquire(String lockName, Duration waitTime) {
		return tryAcquire(lockName, waitTime, LockOptions.defaults());
	}

	@Override
	public Optional<LockHandle> tryAcquire(String lockName, Duration waitTime, LockOptions options) {
		if (lockName == null || lockName.trim().isEmpty()) {
			throw new IllegalArgumentException("lockName must not be blank");
		}
		if (waitTime == null || waitTime.isZero() || waitTime.isNegative()) {
			throw new IllegalArgumentException("waitTime must be a positive duration");
		}
		if (options == null) {
			throw new IllegalArgumentException("options must not be null");
		}
		if (!this.open.get()) {
			throw new EasyRedisLockException(LockErrorCode.LOCK_MANAGER_CLOSED,
					"lock manager is closed; cannot acquire '" + lockName + "'");
		}
		LockSession existing = this.sessionsByThread.get().get(lockName);
		if (existing != null) {
			return Optional.of(reenter(existing, options));
		}
		return acquireFresh(lockName, waitTime, options);
	}

	private LockHandle reenter(LockSession session, LockOptions options) {
		if (options.getLeaseTime() != null && options.getLeaseTime().toMillis() != session.getLeaseMillis()) {
			throw new LockUsageException("nested acquisition of lock '" + session.getLockName()
					+ "' must reuse the session lease; got " + options.getLeaseTime());
		}
		DefaultLockHandle handle = session.reenter();
		LockScripts.Reply reply;
		try {
			reply = runAcquire(session);
		}
		catch (RuntimeException ex) {
			// the count may or may not have been incremented, so the session can no
			// longer trust its bookkeeping; fail closed
			session.transitionToLost(ex);
			throw new LockResultUnknownException(this.client.getInstanceName(), session.getLockName(),
					session.getOwnerToken(), "reenter outcome unknown for lock '" + session.getLockName() + "'", ex);
		}
		if (reply.getStatus() != LockScripts.RESULT_ACQUIRED) {
			session.rollbackHandle(handle);
			session.transitionToLost(null);
			throw lostException(session, "server rejected the reentry; the lock is held by another owner or gone");
		}
		observeServerTime(reply.getServerTimeMillis());
		return handle;
	}

	private Optional<LockHandle> acquireFresh(String lockName, Duration waitTime, LockOptions options) {
		LockWaiterRegistry.Waiter waiter = this.waiters.register(lockName);
		try {
			long deadlineNanos = this.nanoTime.getAsLong() + waitTime.toNanos();
			boolean firstAttempt = true;
			while (true) {
				LockSession session = attemptAcquire(lockName, options);
				if (session != null) {
					return Optional.of(session.innermostHandle());
				}
				long remainingNanos = deadlineNanos - this.nanoTime.getAsLong();
				if (remainingNanos <= 0) {
					return Optional.empty();
				}
				if (!firstAttempt) {
					this.waiters.requeue(waiter);
				}
				firstAttempt = false;
				long parkMillis = Math.min(TimeUnit.NANOSECONDS.toMillis(remainingNanos),
						this.settings.getRecheckInterval().toMillis());
				try {
					waiter.await(Math.max(1L, parkMillis));
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw new LockInterruptedException("interrupted while waiting for lock '" + lockName + "'", ex);
				}
			}
		}
		finally {
			this.waiters.deregister(waiter);
		}
	}

	/**
	 * One fresh acquire attempt.
	 * @return the held session, or {@code null} when the server definitively reported the
	 * lock is held by someone else
	 */
	private LockSession attemptAcquire(String lockName, LockOptions options) {
		boolean watchdogMode = options.getLeaseTime() == null;
		long leaseMillis = watchdogMode ? this.settings.getLeaseTime().toMillis() : options.getLeaseTime().toMillis();
		Map<String, LockSession> ownerSessions = this.sessionsByThread.get();
		LockSession session = new LockSession(this, this, lockName, newOwnerToken(), options.isFencingEnabled(),
				watchdogMode, leaseMillis, this.nanoTime, ownerSessions);
		WorkToken admission = admit(lockName);
		LockScripts.Reply reply;
		try {
			reply = runAcquire(session);
		}
		catch (RuntimeException ex) {
			// outcome unknown: the acquire may have created the entry; best-effort
			// same-token cleanup (count == 1 only), then alarm and fail
			admission.close();
			LockResultUnknownException unknown = new LockResultUnknownException(this.client.getInstanceName(), lockName,
					session.getOwnerToken(), "acquire outcome unknown for lock '" + lockName + "'", ex);
			cleanupAmbiguous(lockName, session.getOwnerToken());
			throw unknown;
		}
		observeServerTime(reply.getServerTimeMillis());
		if (reply.getStatus() != LockScripts.RESULT_ACQUIRED) {
			session.markNeverHeld();
			admission.close();
			return null;
		}
		session.markAcquired(reply.getFencingToken(), reply.getServerTimeMillis());
		this.admissions.put(session, admission);
		ownerSessions.put(lockName, session);
		this.watchdog.track(session);
		return session;
	}

	private WorkToken admit(String lockName) {
		if (this.admissions.size() >= this.settings.getMaxSessions()) {
			throw new EasyRedisLockException(LockErrorCode.SESSION_BUDGET_EXHAUSTED, "session budget exhausted ("
					+ this.settings.getMaxSessions() + "); rejecting acquire of '" + lockName + "'");
		}
		try {
			return this.rootScope.capture();
		}
		catch (RuntimeException ex) {
			throw new EasyRedisLockException(LockErrorCode.LOCK_MANAGER_CLOSED,
					"lock manager scope is not accepting work; cannot acquire '" + lockName + "'", ex);
		}
	}

	private LockScripts.Reply runAcquire(LockSession session) {
		List<Object> args = Arrays.<Object>asList(session.getOwnerToken(), String.valueOf(session.getLeaseMillis()),
				session.isFencingRequested() ? "1" : "0");
		LockScripts.Reply reply = runScript(LockScripts.ACQUIRE_LOCK_SCRIPT,
				Collections.singletonList(session.getLockName()), args);
		session.recordServerTime(reply.getServerTimeMillis());
		return reply;
	}

	@Override
	public void renew(LockSession session) {
		List<Object> args = Arrays.<Object>asList(session.getOwnerToken(), String.valueOf(session.getLeaseMillis()));
		LockScripts.Reply reply = runScript(LockScripts.RENEW_LOCK_SCRIPT,
				Collections.singletonList(session.getLockName()), args);
		session.recordServerTime(reply.getServerTimeMillis());
		observeServerTime(reply.getServerTimeMillis());
		if (reply.getStatus() != LockScripts.RESULT_ACQUIRED) {
			session.transitionToLost(null);
			throw lostException(session, "watchdog renewal found the lock held by another owner or gone");
		}
	}

	@Override
	public boolean isAdmissionValid(LockSession session) {
		WorkToken admission = this.admissions.get(session);
		return admission != null && admission.isValid();
	}

	@Override
	public int release(LockSession session, int expectedCount) {
		List<Object> args = Arrays.<Object>asList(session.getOwnerToken(), String.valueOf(expectedCount));
		LockScripts.Reply reply = runScript(LockScripts.RELEASE_LOCK_SCRIPT,
				Collections.singletonList(session.getLockName()), args);
		session.recordServerTime(reply.getServerTimeMillis());
		observeServerTime(reply.getServerTimeMillis());
		if (reply.getStatus() == LockScripts.RELEASED_DELETED) {
			publishRelease(session.getLockName());
		}
		return reply.getStatus();
	}

	@Override
	public void notifyLost(LockSession session, Throwable cause) {
		deregisterSession(session);
		this.listener.onLost(session.getLockName(), session.getOwnerToken(), cause);
	}

	@Override
	public void notifyReleaseUnknown(LockSession session, Throwable cause) {
		deregisterSession(session);
		this.listener.onReleaseUnknown(session.getLockName(), session.getOwnerToken(), cause);
	}

	@Override
	public void sessionFinished(LockSession session) {
		deregisterSession(session);
	}

	private void deregisterSession(LockSession session) {
		session.deregisterFromOwner();
		this.watchdog.untrack(session);
	}

	/**
	 * Release the admission reference held by a session (scope drain accounting).
	 * @param session the session
	 */
	void releaseAdmission(LockSession session) {
		WorkToken token = this.admissions.remove(session);
		if (token != null) {
			token.close();
		}
	}

	private LockScripts.Reply runScript(String name, List<String> keys, List<Object> args) {
		try {
			byte[] reply = this.rootScope.capture().call(() -> this.client.script().executeRaw(name, keys, args));
			return LockScripts.Reply.parse((reply != null) ? new String(reply, StandardCharsets.UTF_8) : null);
		}
		catch (RuntimeException ex) {
			throw ex;
		}
		catch (Exception ex) {
			throw new EasyRedisLockException(LockErrorCode.LOCK_USAGE, "unexpected checked failure", ex);
		}
	}

	private PubSubSubscription subscribeWake(String lockName, PubSubMessageListener dispatcher) {
		try {
			return this.rootScope.capture()
				.call(() -> this.client.pubSub()
					.subscribe(LockWaiterRegistry.channelFor(lockName), dispatcher, PubSubOverflowPolicy.DROP_NEWEST));
		}
		catch (RuntimeException ex) {
			if (ex instanceof EasyRedisLockException) {
				throw ex;
			}
			throw new EasyRedisLockException(LockErrorCode.LOCK_USAGE,
					"could not subscribe the wake channel for lock '" + lockName + "'", ex);
		}
		catch (Exception ex) {
			throw new EasyRedisLockException(LockErrorCode.LOCK_USAGE, "unexpected checked failure", ex);
		}
	}

	private void publishRelease(String lockName) {
		try {
			this.rootScope.capture().run(() -> {
				this.client.pubSub().publish(LockWaiterRegistry.channelFor(lockName), lockName);
				this.waiters.wakeOne(lockName);
			});
		}
		catch (RuntimeException ex) {
			// notifications are at-most-once; waiters re-check on their timer, so a
			// failed publish only adds latency (design section 11.1)
			this.waiters.wakeOne(lockName);
		}
	}

	private void cleanupAmbiguous(String lockName, String ownerToken) {
		try {
			LockScripts.Reply reply = runScript(LockScripts.CLEANUP_LOCK_SCRIPT, Collections.singletonList(lockName),
					Collections.<Object>singletonList(ownerToken));
			if (reply.getStatus() != LockScripts.RESULT_ACQUIRED) {
				this.listener.onCleanupAmbiguous(lockName, ownerToken, null);
			}
		}
		catch (RuntimeException ex) {
			this.listener.onCleanupAmbiguous(lockName, ownerToken, ex);
		}
	}

	private void observeServerTime(long serverTimeMillis) {
		if (serverTimeMillis <= 0) {
			return;
		}
		long previous = this.lastObservedServerTimeMillis;
		this.lastObservedServerTimeMillis = serverTimeMillis;
		long toleranceMillis = this.settings.getClockDriftTolerance().toMillis();
		if (previous > 0 && serverTimeMillis < previous - toleranceMillis) {
			long now = this.nanoTime.getAsLong();
			if (now - this.lastDriftNotifyNanos > CLOCK_DRIFT_NOTIFY_INTERVAL_NANOS) {
				this.lastDriftNotifyNanos = now;
				this.listener.onClockDrift(previous, serverTimeMillis);
			}
		}
	}

	private String newOwnerToken() {
		return "easyredis-lock:" + this.client.getInstanceName() + ":" + UUID.randomUUID();
	}

	private static LockLostException lostException(LockSession session, String detail) {
		return new LockLostException(
				"lock '" + session.getLockName() + "' (owner " + session.getOwnerToken() + ") is lost: " + detail);
	}

	@Override
	public void close() {
		if (!this.open.compareAndSet(true, false)) {
			return;
		}
		this.waiters.close();
		this.watchdog.shutdown();
		for (Map.Entry<LockSession, WorkToken> entry : this.admissions.entrySet()) {
			LockSession session = entry.getKey();
			session.transitionToLost(null);
			entry.getValue().close();
		}
		this.admissions.clear();
		this.rootScope.close();
	}

	/**
	 * Test hook: number of currently admitted (live) sessions.
	 * @return the admission count
	 */
	int admissionCount() {
		return this.admissions.size();
	}

	/**
	 * Test hook: the watchdog, for resource assertions.
	 * @return the watchdog
	 */
	LockWatchdog getWatchdog() {
		return this.watchdog;
	}

	/**
	 * Test hook: the waiter registry, for resource assertions.
	 * @return the waiter registry
	 */
	LockWaiterRegistry getWaiters() {
		return this.waiters;
	}

}

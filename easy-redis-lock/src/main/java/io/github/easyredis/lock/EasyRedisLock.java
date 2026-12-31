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
import java.util.Optional;

/**
 * Distributed lock manager (design section 11.1): reentrant, Redis-backed locks with
 * per-thread acquisition sessions, a shared bounded watchdog, subscribe-first wakeup with
 * a timed re-check fallback, and optional fencing tokens.
 *
 * <p>
 * Semantics summary:
 * <ul>
 * <li>A lock is a single Redis Hash (owner token, reentry count, optional fencing token)
 * guarded by a lease; acquire/reenter/renew/release are single atomic Lua scripts
 * registered through the core {@code ScriptOps} registry.</li>
 * <li>{@code tryAcquire} returns {@link Optional#empty() empty} only when the server
 * definitively reports the lock is held by someone else. An acquire whose outcome cannot
 * be determined throws {@link LockResultUnknownException} carrying the owner token, after
 * a best-effort same-token cleanup.</li>
 * <li>Same-thread nested acquisitions reuse the acquisition session (same owner and
 * fencing token, incremented count); nested {@link LockHandle}s must close LIFO. Sessions
 * are never inherited across threads (no {@code InheritableThreadLocal}).</li>
 * <li>Fixed-lease sessions expire to {@link LockState#LOST LOST} on a local monotonic
 * deadline; watchdog sessions are renewed at lease/3 and a renewal failure or lost
 * ownership moves them to {@link LockState#LOST LOST} immediately. All terminal states
 * forbid new reentries.</li>
 * </ul>
 *
 * <p>
 * Thread semantics: the manager is thread-safe. Waiting threads share a bounded waiter
 * budget and the instance's shared Pub/Sub subscription connection — no thread or
 * connection is created per lock or per waiter.
 *
 * <p>
 * Lifecycle: managers are created through {@link EasyRedisLocks}. {@link #close() close}
 * stops the watchdog, unsubscribes all wake subscriptions, wakes and cancels all waiters,
 * and moves every live session to {@link LockState#LOST LOST} (fail-closed). The manager
 * participates in the owning client's shutdown through a long-lived work scope: a
 * graceful drain waits for sessions held by admitted business work, and a drain timeout
 * invalidates the scope so subsequent commands fail fast.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisLock extends AutoCloseable {

	/**
	 * Try to acquire the named lock with default options (watchdog lease, no fencing),
	 * waiting up to {@code waitTime}.
	 * @param lockName the logical lock name (the instance key prefix is applied by the
	 * core {@code KeyCodec}; for Redis Cluster use a hash tag such as
	 * {@code "order:{123}"} so the lock hash and the fencing counter share a slot)
	 * @param waitTime the maximum time to wait, must be positive
	 * @return the acquired handle, or empty when the server definitively reported the
	 * lock is held by someone else for the whole wait window
	 * @throws LockResultUnknownException when an acquire outcome cannot be determined
	 * @throws LockInterruptedException when the calling thread is interrupted while
	 * waiting (the interrupt flag is restored)
	 * @throws EasyRedisLockException when the waiter or session budget is exhausted or
	 * the manager is closed
	 * @throws IllegalArgumentException when {@code lockName} is blank or {@code waitTime}
	 * is not positive
	 */
	Optional<LockHandle> tryAcquire(String lockName, Duration waitTime);

	/**
	 * Try to acquire the named lock with explicit options, waiting up to
	 * {@code waitTime}.
	 * @param lockName the logical lock name (see {@link #tryAcquire(String, Duration)}
	 * for hash tag guidance)
	 * @param waitTime the maximum time to wait, must be positive
	 * @param options lease mode and fencing options
	 * @return the acquired handle, or empty when the server definitively reported the
	 * lock is held by someone else for the whole wait window
	 * @throws LockResultUnknownException when an acquire outcome cannot be determined
	 * @throws LockInterruptedException when the calling thread is interrupted while
	 * waiting (the interrupt flag is restored)
	 * @throws EasyRedisLockException when the waiter or session budget is exhausted or
	 * the manager is closed
	 * @throws IllegalArgumentException when arguments are invalid
	 */
	Optional<LockHandle> tryAcquire(String lockName, Duration waitTime, LockOptions options);

	/**
	 * Shut down the manager: stop the watchdog, release all wake subscriptions, cancel
	 * all waiters, and declare every live session {@link LockState#LOST LOST}.
	 * Idempotent.
	 */
	@Override
	void close();

}

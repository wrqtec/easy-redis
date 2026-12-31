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

/**
 * One reentry level of a lock acquisition session (design section 11.1). Each successful
 * {@link EasyRedisLock#tryAcquire tryAcquire} — first-level or nested on the same thread
 * — returns a new handle; all nested handles of a session share the same owner token and
 * fencing token.
 *
 * <p>
 * Thread semantics: handles are bound to the acquiring thread; {@link #close() close}
 * must be called on that thread, and nested handles must be closed in strict LIFO order.
 * Closing out of order throws {@link LockUsageException} without touching Redis — the
 * lock entry is left to expire naturally. Closing the same handle twice is a local no-op.
 *
 * <p>
 * Failure semantics: the last {@code close()} (reentry count reaching zero) executes the
 * atomic release script. If the outcome cannot be determined, the session moves to
 * {@link LockState#RELEASE_UNKNOWN RELEASE_UNKNOWN},
 * {@link LockEventListener#onReleaseUnknown onReleaseUnknown} is invoked, and the close
 * itself stays idempotent — no decrement is ever replayed.
 *
 * @author Easy Redis contributors
 */
public interface LockHandle extends AutoCloseable {

	/**
	 * Return the logical lock name (before instance key prefixing).
	 * @return the lock name
	 */
	String getLockName();

	/**
	 * Return the owner token shared by every nested handle of this session.
	 * @return the owner token
	 */
	String getOwnerToken();

	/**
	 * Return the fencing token of this session, or {@code -1} when fencing was not
	 * requested. The token is generated atomically inside the acquire script only when
	 * the lock hash is first created; nested reentries return the original token and
	 * never re-INCR the counter. The protected resource must atomically reject
	 * generations at or below the maximum it has already seen.
	 * @return the fencing token, or {@code -1} when fencing is disabled
	 */
	long getFencingToken();

	/**
	 * Return the current session state.
	 * @return the state
	 */
	LockState getState();

	/**
	 * Return the current reentry depth of the session.
	 * @return the reentry count
	 */
	int getHoldCount();

	/**
	 * Release this reentry level. See the class javadoc for LIFO, idempotence, and
	 * failure semantics. Never throws checked exceptions; usage violations throw
	 * {@link LockUsageException}, and operating on a lost session throws
	 * {@link LockLostException}.
	 */
	@Override
	void close();

}

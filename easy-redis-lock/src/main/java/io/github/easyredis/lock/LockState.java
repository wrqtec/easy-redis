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
 * Lock acquisition session states (design section 11.1).
 *
 * <p>
 * Allowed transitions:
 * <ul>
 * <li>{@link #ACQUIRING ACQUIRING} to {@link #HELD HELD} when the acquire script confirms
 * ownership;</li>
 * <li>{@link #ACQUIRING ACQUIRING} to {@link #RELEASED RELEASED} when the server
 * definitively reports the lock was not obtained (the session never held anything);</li>
 * <li>{@link #HELD HELD} to {@link #LOST LOST} when the fixed lease deadline (local
 * monotonic clock) passes, a watchdog renewal reports lost ownership or fails, or the
 * owning work scope is invalidated by shutdown drain;</li>
 * <li>{@link #HELD HELD} to {@link #RELEASED RELEASED} when the reentry count reaches
 * zero through a confirmed release;</li>
 * <li>{@link #HELD HELD} to {@link #RELEASE_UNKNOWN RELEASE_UNKNOWN} when a release
 * outcome cannot be determined; local close stays idempotent afterwards and decrements
 * are never replayed.</li>
 * </ul>
 * All terminal states ({@link #LOST LOST}, {@link #RELEASE_UNKNOWN RELEASE_UNKNOWN},
 * {@link #RELEASED RELEASED}) forbid new reentries.
 *
 * @author Easy Redis contributors
 */
public enum LockState {

	/**
	 * An acquire attempt is in flight and no ownership has been confirmed yet.
	 */
	ACQUIRING,

	/**
	 * The session owns the lock on the server; the reentry count is at least one.
	 */
	HELD,

	/**
	 * The lease is considered expired or ownership was lost; the business must stop
	 * touching the protected resource. Fail-closed terminal state.
	 */
	LOST,

	/**
	 * A release was attempted but the outcome is unknown. The local handle is closed
	 * idempotently; the lock entry is left to expire naturally.
	 */
	RELEASE_UNKNOWN,

	/**
	 * The lock entry was removed (or never created) and this session is finished.
	 */
	RELEASED

}

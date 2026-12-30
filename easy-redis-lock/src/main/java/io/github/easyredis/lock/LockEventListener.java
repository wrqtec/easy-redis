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
 * Listener for lock component alarms and observability events (design section 11.1:
 * renewal loss, release-unknown, and ambiguous cleanups must be alarmed). All methods are
 * no-ops by default; implementations must be thread-safe and non-blocking because they
 * are invoked from watchdog and dispatch threads.
 *
 * @author Easy Redis contributors
 */
public interface LockEventListener {

	/**
	 * A listener that ignores every event.
	 */
	LockEventListener NOOP = new LockEventListener() {
	};

	/**
	 * A session transitioned to {@link LockState#LOST LOST}: the fixed-lease deadline
	 * passed, a watchdog renewal reported lost ownership or failed, or shutdown drain
	 * invalidated the owning scope. The business must stop touching the protected
	 * resource.
	 * @param lockName the logical lock name
	 * @param ownerToken the session owner token
	 * @param cause the triggering cause, or {@code null} for a pure lease expiry
	 */
	default void onLost(String lockName, String ownerToken, Throwable cause) {
	}

	/**
	 * A release outcome could not be determined; the session entered
	 * {@link LockState#RELEASE_UNKNOWN RELEASE_UNKNOWN}. The local close stays idempotent
	 * and the lock entry is left to expire naturally.
	 * @param lockName the logical lock name
	 * @param ownerToken the session owner token
	 * @param cause the cause of the unknown outcome
	 */
	default void onReleaseUnknown(String lockName, String ownerToken, Throwable cause) {
	}

	/**
	 * An acquire finished without a definitive server answer and the best-effort
	 * same-token cleanup could not prove the ambiguous entry was removed (it may not
	 * exist, may be held by the same token with a higher reentry count, or the cleanup
	 * itself failed). Operators should reconcile the entry.
	 * @param lockName the logical lock name
	 * @param ownerToken the ambiguous acquisition owner token
	 * @param cause the cleanup failure, or {@code null} when the entry simply did not
	 * match the cleanup condition
	 */
	default void onCleanupAmbiguous(String lockName, String ownerToken, Throwable cause) {
	}

	/**
	 * Server time (Redis {@code TIME}) moved backwards beyond the configured tolerance
	 * between two script responses. Local monotonic deadlines remain authoritative for
	 * {@link LockState#LOST LOST} transitions; this event is observability only.
	 * @param previousServerTimeMillis the previously observed server time
	 * @param currentServerTimeMillis the newly observed server time
	 */
	default void onClockDrift(long previousServerTimeMillis, long currentServerTimeMillis) {
	}

}

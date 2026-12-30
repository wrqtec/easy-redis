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
 * Lock component error codes. Extends the unified {@code ER-xxx} naming scheme with an
 * {@code ER-LOCK-} family (design section 11.1); every {@link EasyRedisLockException}
 * message is prefixed with its code.
 *
 * @author Easy Redis contributors
 */
public enum LockErrorCode {

	/**
	 * The lock session was declared lost: the fixed-lease deadline passed, a watchdog
	 * renewal reported lost ownership or failed, or the owning work scope was
	 * invalidated. The business must stop touching the protected resource.
	 */
	LOCK_LOST("ER-LOCK-001"),

	/**
	 * The wait queue is full: the lock manager already tracks the configured maximum
	 * number of waiters. Fail fast instead of queueing unboundedly.
	 */
	WAITER_BUDGET_EXHAUSTED("ER-LOCK-002"),

	/**
	 * API usage violation: nested handles were closed out of LIFO order, or a handle of a
	 * finished session was used.
	 */
	LOCK_USAGE("ER-LOCK-003"),

	/**
	 * The calling thread was interrupted while waiting for the lock. The interrupt flag
	 * is restored before the exception is thrown.
	 */
	LOCK_INTERRUPTED("ER-LOCK-004"),

	/**
	 * Convenience signal for the {@code orElseThrow} idiom when
	 * {@link EasyRedisLock#tryAcquire tryAcquire} returns empty after the server
	 * definitively reported the lock is held by someone else.
	 */
	LOCK_NOT_ACQUIRED("ER-LOCK-005"),

	/**
	 * The session budget is full: the lock manager already tracks the configured maximum
	 * number of live sessions. Fail closed instead of growing unboundedly.
	 */
	SESSION_BUDGET_EXHAUSTED("ER-LOCK-006"),

	/**
	 * The lock manager has been closed and no longer accepts new acquisitions.
	 */
	LOCK_MANAGER_CLOSED("ER-LOCK-007"),

	/**
	 * Server time moved backwards between two script responses, or drifted beyond the
	 * configured tolerance against the locally observed rate.
	 */
	CLOCK_DRIFT_DETECTED("ER-LOCK-008");

	private final String code;

	LockErrorCode(String code) {
		this.code = code;
	}

	/**
	 * Return the stable {@code ER-LOCK-xxx} code.
	 * @return the code
	 */
	public String getCode() {
		return this.code;
	}

}

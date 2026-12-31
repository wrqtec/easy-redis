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
 * Convenience exception for the {@code tryAcquire(...).orElseThrow(...)} idiom when the
 * server definitively reported that the lock is held by someone else. This is a
 * business-level signal, not a failure.
 *
 * <p>
 * Error code: {@link LockErrorCode#LOCK_NOT_ACQUIRED LOCK_NOT_ACQUIRED}
 * ({@code ER-LOCK-005}).
 *
 * @author Easy Redis contributors
 */
public class LockNotAcquiredException extends EasyRedisLockException {

	private static final long serialVersionUID = 1L;

	private final String lockName;

	/**
	 * Create the exception.
	 * @param lockName the logical lock name that was not acquired
	 */
	public LockNotAcquiredException(String lockName) {
		super(LockErrorCode.LOCK_NOT_ACQUIRED, "lock was not acquired: " + lockName);
		this.lockName = lockName;
	}

	/**
	 * Return the logical lock name.
	 * @return the lock name
	 */
	public String getLockName() {
		return this.lockName;
	}

}

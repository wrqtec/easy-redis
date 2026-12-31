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
 * Thrown when nested {@link LockHandle}s are closed out of LIFO order, or when a handle
 * of a finished session is misused. Redis is never touched on this path; the lock entry
 * is left to expire naturally.
 *
 * <p>
 * Error code: {@link LockErrorCode#LOCK_USAGE LOCK_USAGE} ({@code ER-LOCK-003}).
 *
 * @author Easy Redis contributors
 */
public class LockUsageException extends EasyRedisLockException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param message the detail message
	 */
	public LockUsageException(String message) {
		super(LockErrorCode.LOCK_USAGE, message);
	}

}

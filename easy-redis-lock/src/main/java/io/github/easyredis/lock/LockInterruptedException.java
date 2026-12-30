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
 * Thrown when the calling thread is interrupted while waiting to acquire a lock. The
 * waiter and its subscription resources are released, the interrupt flag is restored, and
 * a best-effort same-token cleanup of a possibly completed acquire is attempted before
 * this exception is thrown.
 *
 * <p>
 * Error code: {@link LockErrorCode#LOCK_INTERRUPTED LOCK_INTERRUPTED}
 * ({@code ER-LOCK-004}).
 *
 * @author Easy Redis contributors
 */
public class LockInterruptedException extends EasyRedisLockException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param message the detail message
	 */
	public LockInterruptedException(String message) {
		super(LockErrorCode.LOCK_INTERRUPTED, message);
	}

	/**
	 * Create the exception with a cause.
	 * @param message the detail message
	 * @param cause the cause
	 */
	public LockInterruptedException(String message, Throwable cause) {
		super(LockErrorCode.LOCK_INTERRUPTED, message, cause);
	}

}

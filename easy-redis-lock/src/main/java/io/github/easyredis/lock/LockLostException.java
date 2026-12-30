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
 * Thrown when an operation is attempted on a lock session that has been declared lost
 * (fixed-lease deadline passed, watchdog renewal failed or reported lost ownership, or
 * shutdown drain invalidated the owning scope). Fail-closed: the business must stop
 * touching the protected resource.
 *
 * <p>
 * Error code: {@link LockErrorCode#LOCK_LOST LOCK_LOST} ({@code ER-LOCK-001}).
 *
 * @author Easy Redis contributors
 */
public class LockLostException extends EasyRedisLockException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param message the detail message
	 */
	public LockLostException(String message) {
		super(LockErrorCode.LOCK_LOST, message);
	}

	/**
	 * Create the exception with a cause.
	 * @param message the detail message
	 * @param cause the cause
	 */
	public LockLostException(String message, Throwable cause) {
		super(LockErrorCode.LOCK_LOST, message, cause);
	}

}

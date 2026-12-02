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
 * Base unchecked exception of the lock component. Carries a {@link LockErrorCode} and
 * prefixes the message with the stable {@code ER-LOCK-xxx} code, mirroring the unified
 * exception style of {@code easy-redis-core}.
 *
 * @author Easy Redis contributors
 */
public class EasyRedisLockException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final LockErrorCode errorCode;

	/**
	 * Create an exception.
	 * @param errorCode the lock error code
	 * @param message the detail message
	 */
	public EasyRedisLockException(LockErrorCode errorCode, String message) {
		super("[" + errorCode.getCode() + "] " + message);
		this.errorCode = errorCode;
	}

	/**
	 * Create an exception with a cause.
	 * @param errorCode the lock error code
	 * @param message the detail message
	 * @param cause the cause
	 */
	public EasyRedisLockException(LockErrorCode errorCode, String message, Throwable cause) {
		super("[" + errorCode.getCode() + "] " + message, cause);
		this.errorCode = errorCode;
	}

	/**
	 * Return the lock error code.
	 * @return the error code
	 */
	public LockErrorCode getErrorCode() {
		return this.errorCode;
	}

}

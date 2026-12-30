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

import io.github.easyredis.core.exception.ResultUnknownException;

/**
 * Thrown when an acquire attempt timed out or otherwise finished without a definitive
 * server answer. Carries the lock name and the owner token so operators can locate and
 * reconcile the possibly created lock entry; the lock component additionally attempts a
 * best-effort same-token cleanup (only when the reentry count is exactly one) and raises
 * an alarm through {@link LockEventListener#onCleanupAmbiguous onCleanupAmbiguous}.
 *
 * <p>
 * Error code: {@code ER-CMD-002} ({@code RESULT_UNKNOWN}, inherited from
 * {@link ResultUnknownException}).
 *
 * @author Easy Redis contributors
 */
public class LockResultUnknownException extends ResultUnknownException {

	private static final long serialVersionUID = 1L;

	private final String lockName;

	private final String ownerToken;

	/**
	 * Create the exception.
	 * @param instanceName the logical instance name
	 * @param lockName the logical lock name
	 * @param ownerToken the owner token of the ambiguous acquisition attempt
	 * @param message the detail message
	 * @param cause the cause, or {@code null}
	 */
	public LockResultUnknownException(String instanceName, String lockName, String ownerToken, String message,
			Throwable cause) {
		super(instanceName, message, cause);
		this.lockName = lockName;
		this.ownerToken = ownerToken;
	}

	/**
	 * Return the logical lock name.
	 * @return the lock name
	 */
	public String getLockName() {
		return this.lockName;
	}

	/**
	 * Return the owner token used by the ambiguous acquisition attempt.
	 * @return the owner token
	 */
	public String getOwnerToken() {
		return this.ownerToken;
	}

}

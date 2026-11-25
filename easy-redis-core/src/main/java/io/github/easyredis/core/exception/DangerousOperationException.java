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
package io.github.easyredis.core.exception;

/**
 * Raised when a dangerous operation (for example an O(N) command that is disabled by
 * policy) is attempted through the business API. The exception is programmatically
 * recognizable so callers can distinguish a policy rejection from a Redis failure.
 *
 * @author Easy Redis contributors
 */
public class DangerousOperationException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param instanceName the affected instance
	 * @param message a sanitized message, never containing raw keys or values
	 */
	public DangerousOperationException(String instanceName, String message) {
		super(EasyRedisErrorCode.DANGEROUS_OPERATION_DISABLED, instanceName, message, null);
	}

}

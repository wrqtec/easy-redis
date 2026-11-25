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
 * Raised when a caller exhausts its total deadline while waiting for a backpressure
 * permit. Distinct from a command timeout: no command was sent.
 *
 * @author Easy Redis contributors
 */
public class BackpressureTimeoutException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create a backpressure timeout.
	 * @param instanceName the saturated instance
	 * @param message a sanitized message including the waited budget
	 */
	public BackpressureTimeoutException(String instanceName, String message) {
		super(EasyRedisErrorCode.BACKPRESSURE_WAIT_TIMEOUT, instanceName, message, null);
	}

	/**
	 * Create a backpressure timeout preserving the underlying cause (for example an
	 * interrupt while parked on the permit queue).
	 * @param instanceName the saturated instance
	 * @param message a sanitized message including the waited budget
	 * @param cause the underlying cause
	 */
	public BackpressureTimeoutException(String instanceName, String message, Throwable cause) {
		super(EasyRedisErrorCode.BACKPRESSURE_WAIT_TIMEOUT, instanceName, message, cause);
	}

}

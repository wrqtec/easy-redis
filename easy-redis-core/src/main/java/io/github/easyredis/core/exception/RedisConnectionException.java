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
 * Raised when connecting to Redis fails. Connection failures are reported separately from
 * configuration failures so a temporarily unreachable Redis never looks like a deployment
 * error.
 *
 * @author Easy Redis contributors
 */
public class RedisConnectionException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create a connection exception.
	 * @param errorCode a {@code CONNECTION_*} failure code
	 * @param instanceName the instance at fault
	 * @param message a sanitized message, never containing credentials
	 * @param cause the transport-level cause
	 */
	public RedisConnectionException(EasyRedisErrorCode errorCode, String instanceName, String message,
			Throwable cause) {
		super(errorCode, instanceName, message, cause);
	}

}

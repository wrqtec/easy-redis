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
 * Raised when configuration is invalid. Configuration failures are distinct from
 * connection failures: they are detected before any connection attempt and always fail
 * fast with an actionable message.
 *
 * @author Easy Redis contributors
 */
public class EasyRedisConfigurationException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create a configuration exception.
	 * @param errorCode a {@code CFG_*} failure code
	 * @param message an actionable, sanitized message
	 */
	public EasyRedisConfigurationException(EasyRedisErrorCode errorCode, String message) {
		super(errorCode, message);
	}

	/**
	 * Create a configuration exception bound to an instance.
	 * @param errorCode a {@code CFG_*} failure code
	 * @param instanceName the instance at fault
	 * @param message an actionable, sanitized message
	 */
	public EasyRedisConfigurationException(EasyRedisErrorCode errorCode, String instanceName, String message) {
		super(errorCode, instanceName, message, null);
	}

	/**
	 * Create a configuration exception with an underlying cause.
	 * @param errorCode a {@code CFG_*} failure code
	 * @param message an actionable, sanitized message
	 * @param cause the underlying parse or bind failure
	 */
	public EasyRedisConfigurationException(EasyRedisErrorCode errorCode, String message, Throwable cause) {
		super(errorCode, message, cause);
	}

	/**
	 * Create a configuration exception bound to an instance, with an underlying cause.
	 * @param errorCode a {@code CFG_*} failure code
	 * @param instanceName the instance at fault
	 * @param message an actionable, sanitized message
	 * @param cause the underlying failure
	 */
	public EasyRedisConfigurationException(EasyRedisErrorCode errorCode, String instanceName, String message,
			Throwable cause) {
		super(errorCode, instanceName, message, cause);
	}

}

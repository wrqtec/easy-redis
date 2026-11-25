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
 * Raised when a command exceeds the caller deadline. A timeout does <em>not</em> prove
 * the server did not execute the command; when that distinction matters the failure is
 * surfaced as {@link ResultUnknownException} instead.
 *
 * @author Easy Redis contributors
 */
public class RedisCommandTimeoutException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create a timeout exception.
	 * @param instanceName the instance at fault
	 * @param message a sanitized message including the elapsed budget
	 * @param cause the underlying timeout, may be {@code null}
	 */
	public RedisCommandTimeoutException(String instanceName, String message, Throwable cause) {
		super(EasyRedisErrorCode.COMMAND_TIMEOUT, instanceName, message, cause);
	}

}

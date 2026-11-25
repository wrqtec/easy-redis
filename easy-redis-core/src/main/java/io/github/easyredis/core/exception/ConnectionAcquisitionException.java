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
 * Raised when acquiring a connection fails <b>before any command was constructed or
 * written</b>. This subtype is the explicit proof the retry matrix relies on: an
 * operation that failed with it provably never reached the server and may be retried when
 * the operator opted in. Any connection failure after dispatch must use plain
 * {@link RedisConnectionException} instead, which the classifier treats as
 * result-unknown.
 *
 * @author Easy Redis contributors
 */
public final class ConnectionAcquisitionException extends RedisConnectionException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create an acquisition failure.
	 * @param instanceName the instance at fault
	 * @param message a sanitized message, never containing credentials
	 * @param cause the transport-level cause
	 */
	public ConnectionAcquisitionException(String instanceName, String message, Throwable cause) {
		super(EasyRedisErrorCode.CONNECTION_FAILED, instanceName, message, cause);
	}

}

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
 * Root of the easy-redis exception hierarchy. Every failure raised by the core carries a
 * stable {@link EasyRedisErrorCode} so callers can catch one type and still classify
 * precisely. Messages must never contain credentials, full key material or values; the
 * original cause chain is always preserved.
 *
 * @author Easy Redis contributors
 */
public class EasyRedisException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final EasyRedisErrorCode errorCode;

	private final String instanceName;

	/**
	 * Create an exception.
	 * @param errorCode the stable failure code
	 * @param message a human-readable, sanitized message
	 */
	public EasyRedisException(EasyRedisErrorCode errorCode, String message) {
		this(errorCode, null, message, null);
	}

	/**
	 * Create an exception with a cause.
	 * @param errorCode the stable failure code
	 * @param message a human-readable, sanitized message
	 * @param cause the original cause, may be {@code null}
	 */
	public EasyRedisException(EasyRedisErrorCode errorCode, String message, Throwable cause) {
		this(errorCode, null, message, cause);
	}

	/**
	 * Create an exception bound to a named instance.
	 * @param errorCode the stable failure code
	 * @param instanceName the instance the failure belongs to, may be {@code null}
	 * @param message a human-readable, sanitized message
	 * @param cause the original cause, may be {@code null}
	 */
	public EasyRedisException(EasyRedisErrorCode errorCode, String instanceName, String message, Throwable cause) {
		super(message, cause);
		if (errorCode == null) {
			throw new IllegalArgumentException("errorCode must not be null");
		}
		this.errorCode = errorCode;
		this.instanceName = instanceName;
	}

	/**
	 * Return the stable failure code.
	 * @return the code, never {@code null}
	 */
	public EasyRedisErrorCode getErrorCode() {
		return this.errorCode;
	}

	/**
	 * Return the instance this failure belongs to.
	 * @return the instance name, or {@code null} when not instance-scoped
	 */
	public String getInstanceName() {
		return this.instanceName;
	}

	@Override
	public String getMessage() {
		String base = super.getMessage();
		StringBuilder sb = new StringBuilder(this.errorCode.code().length() + 8 + base.length());
		sb.append('[').append(this.errorCode.code()).append(']');
		if (this.instanceName != null) {
			sb.append(" [instance=").append(this.instanceName).append(']');
		}
		sb.append(' ').append(base);
		return sb.toString();
	}

}

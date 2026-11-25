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
 * Raised when the outcome of an executed-or-maybe-executed command cannot be determined.
 * Callers must not retry blindly: the operation may have been applied. Retry is only safe
 * through APIs that carry a server-side deduplication record.
 *
 * @author Easy Redis contributors
 */
public class ResultUnknownException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create a result-unknown exception.
	 * @param instanceName the instance at fault
	 * @param message a sanitized message
	 * @param cause the underlying failure, may be {@code null}
	 */
	public ResultUnknownException(String instanceName, String message, Throwable cause) {
		super(EasyRedisErrorCode.RESULT_UNKNOWN, instanceName, message, cause);
	}

}

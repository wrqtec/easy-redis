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
 * Raised when the audit sink cannot persist a required audit event. The management plane
 * fails closed: a management operation whose INTENT cannot be recorded is never executed,
 * and an operation whose OUTCOME cannot be recorded — not even as UNKNOWN — is reported
 * to the caller with this exception because its result can no longer be trusted for
 * reconciliation.
 *
 * @author Easy Redis contributors
 */
public class AuditUnavailableException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param instanceName the affected instance
	 * @param message a sanitized message, never containing credentials or raw keys
	 * @param cause the sink failure
	 */
	public AuditUnavailableException(String instanceName, String message, Throwable cause) {
		super(EasyRedisErrorCode.AUDIT_UNAVAILABLE, instanceName, message, cause);
	}

}

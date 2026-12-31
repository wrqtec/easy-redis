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
package io.github.easyredis.core.admin;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

/**
 * One audit event of the management plane. An INTENT is recorded synchronously before the
 * operation runs — if it cannot be persisted the operation is forbidden. An OUTCOME is
 * recorded after execution; when the OUTCOME cannot be persisted the result is marked
 * {@link Outcome#UNKNOWN UNKNOWN} for reconciliation — the executed management action is
 * never pretended to be rolled back.
 *
 * <p>
 * Arguments are masked before they reach this type; raw keys, values and credentials are
 * never part of an audit event.
 *
 * @author Easy Redis contributors
 */
public final class AuditEvent {

	/**
	 * The phase of the audited operation.
	 */
	public enum Phase {

		/**
		 * Persisted before the operation executes.
		 */
		INTENT,

		/**
		 * Persisted after the operation executed.
		 */
		OUTCOME

	}

	/**
	 * The result of an executed operation.
	 */
	public enum Outcome {

		/**
		 * The operation succeeded.
		 */
		SUCCESS,

		/**
		 * The operation failed with a known error.
		 */
		FAILED,

		/**
		 * The operation executed but its result could not be audited reliably.
		 */
		UNKNOWN

	}

	private final Phase phase;

	private final Outcome outcome;

	private final Instant timestamp;

	private final String principal;

	private final String instanceName;

	private final String operation;

	private final List<String> maskedArguments;

	private final String detail;

	private AuditEvent(Phase phase, Outcome outcome, String principal, String instanceName, String operation,
			List<String> maskedArguments, String detail) {
		this.phase = phase;
		this.outcome = outcome;
		this.timestamp = Instant.now();
		this.principal = principal;
		this.instanceName = instanceName;
		this.operation = operation;
		this.maskedArguments = Collections.unmodifiableList(new java.util.ArrayList<>(maskedArguments));
		this.detail = detail;
	}

	/**
	 * Create an INTENT event.
	 * @param principal the calling principal from the security SPI
	 * @param instanceName the target instance
	 * @param operation the management operation
	 * @param maskedArguments masked arguments, never raw keys or values
	 * @return the event
	 */
	public static AuditEvent intent(String principal, String instanceName, String operation,
			List<String> maskedArguments) {
		return new AuditEvent(Phase.INTENT, null, principal, instanceName, operation, maskedArguments, null);
	}

	/**
	 * Create an OUTCOME event.
	 * @param principal the calling principal
	 * @param instanceName the target instance
	 * @param operation the management operation
	 * @param maskedArguments masked arguments
	 * @param outcome the result
	 * @param detail sanitized detail (for example the failure summary), may be null
	 * @return the event
	 */
	public static AuditEvent outcome(String principal, String instanceName, String operation,
			List<String> maskedArguments, Outcome outcome, String detail) {
		return new AuditEvent(Phase.OUTCOME, outcome, principal, instanceName, operation, maskedArguments, detail);
	}

	/**
	 * The phase.
	 * @return INTENT or OUTCOME
	 */
	public Phase getPhase() {
		return this.phase;
	}

	/**
	 * The outcome; null for INTENT events.
	 * @return the outcome or null
	 */
	public Outcome getOutcome() {
		return this.outcome;
	}

	/**
	 * The event timestamp.
	 * @return the timestamp
	 */
	public Instant getTimestamp() {
		return this.timestamp;
	}

	/**
	 * The calling principal, never a credential.
	 * @return the principal name
	 */
	public String getPrincipal() {
		return this.principal;
	}

	/**
	 * The target instance.
	 * @return the instance name
	 */
	public String getInstanceName() {
		return this.instanceName;
	}

	/**
	 * The management operation.
	 * @return the operation name
	 */
	public String getOperation() {
		return this.operation;
	}

	/**
	 * Masked arguments.
	 * @return an immutable list
	 */
	public List<String> getMaskedArguments() {
		return this.maskedArguments;
	}

	/**
	 * Sanitized detail; null when absent.
	 * @return the detail or null
	 */
	public String getDetail() {
		return this.detail;
	}

	@Override
	public String toString() {
		return "AuditEvent{phase=" + this.phase + ", outcome=" + this.outcome + ", principal='" + this.principal
				+ "', instance='" + this.instanceName + "', operation='" + this.operation + "'}";
	}

}

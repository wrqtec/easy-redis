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
 * Stable, machine-readable failure codes. Codes are part of the public contract: once
 * published they are never renumbered or repurposed, so operators can alert on them and
 * documentation can reference them permanently.
 *
 * @author Easy Redis contributors
 */
public enum EasyRedisErrorCode {

	/**
	 * An instance name does not match {@code [a-z][a-z0-9-]*}.
	 */
	CFG_INVALID_INSTANCE_NAME("ER-CFG-001", "Invalid instance name"),

	/**
	 * An instance name collides with a reserved name such as {@code default}.
	 */
	CFG_RESERVED_INSTANCE_NAME("ER-CFG-002", "Reserved instance name"),

	/**
	 * The instance defines no Redis node address.
	 */
	CFG_NO_NODES("ER-CFG-003", "No Redis nodes configured"),

	/**
	 * A non-zero database was configured for Cluster mode.
	 */
	CFG_CLUSTER_DATABASE("ER-CFG-004", "Cluster mode only supports database 0"),

	/**
	 * Sentinel mode is missing the master name.
	 */
	CFG_SENTINEL_MASTER_REQUIRED("ER-CFG-005", "Sentinel master name is required"),

	/**
	 * A timeout or duration value is out of range or unparseable.
	 */
	CFG_INVALID_TIMEOUT("ER-CFG-006", "Invalid timeout value"),

	/**
	 * A capacity limit is out of range.
	 */
	CFG_INVALID_CAPACITY("ER-CFG-007", "Invalid capacity value"),

	/**
	 * {@code primary-instance} refers to an instance that does not exist.
	 */
	CFG_PRIMARY_INSTANCE_UNKNOWN("ER-CFG-008", "Unknown primary instance"),

	/**
	 * A lookup referenced an instance name that is not registered.
	 */
	CFG_UNKNOWN_INSTANCE("ER-CFG-009", "Unknown instance"),

	/**
	 * No primary instance can be resolved for an unqualified lookup.
	 */
	CFG_NO_PRIMARY("ER-CFG-010", "No primary instance resolvable"),

	/**
	 * More than one candidate was found for a singleton SPI contract.
	 */
	CFG_AMBIGUOUS_SPI("ER-CFG-011", "Ambiguous SPI candidates"),

	/**
	 * A read preference was requested that the deployment mode cannot serve.
	 */
	CFG_READ_PREFERENCE_UNSUPPORTED("ER-CFG-012", "Read preference unsupported by mode"),

	/**
	 * A duration string could not be parsed.
	 */
	CFG_INVALID_DURATION("ER-CFG-013", "Invalid duration string"),

	/**
	 * A configuration value is syntactically valid but not supported.
	 */
	CFG_INVALID_VALUE("ER-CFG-014", "Invalid configuration value"),

	/**
	 * Two instances were declared with the same name.
	 */
	CFG_DUPLICATE_INSTANCE("ER-CFG-015", "Duplicate instance name"),

	/**
	 * Invalid retry configuration.
	 */
	CFG_INVALID_RETRY("ER-CFG-016", "Invalid retry configuration"),

	/**
	 * Connecting to Redis failed.
	 */
	CONNECTION_FAILED("ER-CONN-001", "Connection to Redis failed"),

	/**
	 * The connection is down and the configured policy rejects queueing.
	 */
	CONNECTION_DISCONNECTED("ER-CONN-002", "Connection is disconnected"),

	/**
	 * A command exceeded the caller deadline. The server may still have executed it.
	 */
	COMMAND_TIMEOUT("ER-CMD-001", "Command timed out"),

	/**
	 * The command outcome cannot be determined; it may or may not have been applied.
	 */
	RESULT_UNKNOWN("ER-CMD-002", "Command result unknown"),

	/**
	 * Keys of one operation map to more than one Cluster slot.
	 */
	CROSS_SLOT("ER-CMD-003", "Keys map to different cluster slots"),

	/**
	 * A multi-key operation completed only partially; partial results are attached.
	 */
	PARTIAL_SUCCESS("ER-CMD-004", "Operation completed partially"),

	/**
	 * An administrative operation was invoked while the management plane is disabled.
	 */
	ADMIN_OPERATION_DISABLED("ER-CMD-005", "Administrative operation is disabled"),

	/**
	 * The audit sink could not persist the required audit event; the management plane
	 * fails closed.
	 */
	AUDIT_UNAVAILABLE("ER-CMD-006", "Audit sink unavailable"),

	/**
	 * A dangerous O(N) or otherwise risky operation is disabled by policy.
	 */
	DANGEROUS_OPERATION_DISABLED("ER-CMD-007", "Dangerous operation is disabled by policy"),

	/**
	 * A write without TTL was attempted while the TTL policy is {@code reject}.
	 */
	TTL_REQUIRED("ER-CMD-008", "TTL is required by policy"),

	/**
	 * A value exceeded the BigKey threshold while the policy is {@code reject}.
	 */
	BIG_KEY_REJECTED("ER-CMD-009", "Value rejected by the BigKey policy"),

	/**
	 * A work scope or token was used after it stopped accepting work, was invalidated by
	 * a drain timeout, or its owning instance is shutting down.
	 */
	SCOPE_INVALIDATED("ER-CMD-010", "Work scope invalidated"),

	/**
	 * A composite SCAN cursor expired (idle/absolute lifetime) or was invalidated by a
	 * cluster topology epoch change; the caller must start a fresh scan.
	 */
	SCAN_CURSOR_INVALIDATED("ER-CMD-011", "Scan cursor invalidated"),

	/**
	 * A composite SCAN cursor pins a cluster topology epoch that no longer matches the
	 * current topology (or was explicitly invalidated); resuming would silently splice
	 * two generations of cursors. The caller must start a fresh scan.
	 */
	SCAN_CURSOR_STALE("ER-CMD-014", "Scan cursor topology epoch is stale"),

	/**
	 * The cluster topology has not been loaded yet, so no master layout is available to
	 * plan a scan against; the caller may retry once the refresh completes.
	 */
	TOPOLOGY_NOT_LOADED("ER-CMD-015", "Cluster topology not loaded yet"),

	/**
	 * An {@code EVAL} with inline source was requested while arbitrary script execution
	 * is disabled; only pre-registered, reviewed scripts may run by default.
	 */
	ARBITRARY_EVAL_DISABLED("ER-CMD-012", "Arbitrary EVAL is disabled"),

	/**
	 * A script name was executed that is not present in the instance's
	 * {@code ScriptManager} registry.
	 */
	SCRIPT_NOT_REGISTERED("ER-CMD-013", "Script is not registered"),

	/**
	 * The in-flight or waiting-caller budget is exhausted; the call was rejected fast.
	 */
	BACKPRESSURE_QUEUE_FULL("ER-BP-001", "Backpressure budget exhausted"),

	/**
	 * A caller waited too long for a backpressure permit.
	 */
	BACKPRESSURE_WAIT_TIMEOUT("ER-BP-002", "Timed out waiting for a permit"),

	/**
	 * Serialization or deserialization failed.
	 */
	SERIALIZATION_FAILED("ER-SER-001", "Serialization failed"),

	/**
	 * No serializer can handle the requested type or payload.
	 */
	SERIALIZATION_UNSUPPORTED("ER-SER-002", "Unsupported serialization"),

	/**
	 * Fail-open was configured without an explicit business fallback handler.
	 */
	FALLBACK_REQUIRED("ER-CMD-016", "Explicit Redis fallback handler required");

	private final String code;

	private final String summary;

	EasyRedisErrorCode(String code, String summary) {
		this.code = code;
		this.summary = summary;
	}

	/**
	 * Return the stable public code, e.g. {@code ER-CFG-004}.
	 * @return the code, never {@code null}
	 */
	public String code() {
		return this.code;
	}

	/**
	 * Return a short human-readable summary of the failure category.
	 * @return the summary, never {@code null}
	 */
	public String summary() {
		return this.summary;
	}

}

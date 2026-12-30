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
package io.github.easyredis.core.observability;

/**
 * Stable observation names and the complete low-cardinality attribute whitelist for
 * easy-redis command observations. Both the Micrometer and Brave bindings use these
 * constants so their exported spans have the same semantic attributes.
 *
 * <p>
 * The only values supplied by the execution engine are the configured logical instance
 * name and its short, static operation label (for example {@code "string.get"}). Keys,
 * key patterns, values, Pub/Sub channel names, scripts and exception messages are never
 * observation attributes.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisObservations {

	/**
	 * Observation name shared by every Redis command.
	 */
	public static final String NAME = "easyredis.command";

	/**
	 * Attribute for the static operation label, such as {@code "string.get"}.
	 */
	public static final String TAG_OPERATION = "operation";

	/**
	 * OpenTelemetry-compatible database system attribute. Its value is always
	 * {@link #DB_SYSTEM_REDIS DB_SYSTEM_REDIS}.
	 */
	public static final String TAG_DB_SYSTEM = "db.system";

	/**
	 * Attribute for the configured logical instance name.
	 */
	public static final String TAG_INSTANCE = "instance";

	/**
	 * Attribute for the bounded command label. It intentionally has the same value as
	 * {@link #TAG_OPERATION TAG_OPERATION}; the two names serve the operation and command
	 * conventions without deriving a misleading Redis wire command from a compound
	 * operation label.
	 */
	public static final String TAG_COMMAND = "command";

	/**
	 * The only value of {@link #TAG_DB_SYSTEM TAG_DB_SYSTEM}.
	 */
	public static final String DB_SYSTEM_REDIS = "redis";

	/**
	 * Return an observation-safe view of a failure. The original exception is still
	 * thrown to the caller; this separate error exposes only its class name to tracing
	 * handlers, without a cause, original stack trace or potentially sensitive message.
	 * @param error original command failure
	 * @return sanitized error for
	 * {@link EasyRedisObservation.CommandObservation#error(Throwable) error}
	 */
	public static Throwable sanitizeError(Throwable error) {
		if (error == null) {
			throw new IllegalArgumentException("error must not be null");
		}
		return new SanitizedObservationException(error.getClass().getName());
	}

	private EasyRedisObservations() {
	}

	private static final class SanitizedObservationException extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private SanitizedObservationException(String errorType) {
			super(errorType);
		}

	}

}

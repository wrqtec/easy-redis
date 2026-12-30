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
package io.github.easyredis.core.retry;

/**
 * The retry matrix (ADR-11). Default is <b>never retry</b>. This matrix is the single
 * place that decides whether an operation category may be attempted again, and under
 * which proof. Command names alone never decide retryability — final-state idempotency
 * does not imply replayable results or side effects.
 *
 * <p>
 * Decisions:
 * <ul>
 * <li>{@link CommandCategory#PLAIN_READ PLAIN_READ} — retryable only when the operator
 * explicitly opted in via {@link RetrySettings#isRetryEnabled() isRetryEnabled}.</li>
 * <li>{@link CommandCategory#PLAIN_WRITE PLAIN_WRITE} — retryable only for failures
 * classified {@link FailureClassification#FAILED_BEFORE_SEND FAILED_BEFORE_SEND}.
 * Attaching a token to INCR/LPUSH does <b>not</b> make them idempotent and changes
 * nothing here.</li>
 * <li>{@link CommandCategory#DEDUP_WRITE DEDUP_WRITE} — retryable only through the
 * dedicated dedupe write APIs, and only once a real server-side dedupe record exists for
 * the caller-supplied token; before that record exists the operation is treated as a
 * plain write.</li>
 * <li>{@link CommandCategory#NX_OR_TTL_WRITE NX_OR_TTL_WRITE}, {@link CommandCategory#LUA
 * LUA}, {@link CommandCategory#PIPELINE PIPELINE}, {@link CommandCategory#MULTI_KEY_SPLIT
 * MULTI_KEY_SPLIT} — never retried: SET NX/PX and TTL writes can succeed again after
 * lease expiry, scripts and pipelines have non-atomic partial effects, and split
 * multi-key operations leave partial state.</li>
 * </ul>
 *
 * @author Easy Redis contributors
 */
public final class RetryMatrix {

	private RetryMatrix() {
	}

	/**
	 * Operation categories the matrix distinguishes.
	 */
	public enum CommandCategory {

		/**
		 * A plain read with no side effects (GET, EXISTS, HGETALL, …).
		 */
		PLAIN_READ,

		/**
		 * A plain write without conditional or expiring semantics (SET, INCR, LPUSH, …).
		 */
		PLAIN_WRITE,

		/**
		 * A conditional or expiring write: SET NX/PX or any write carrying a TTL.
		 */
		NX_OR_TTL_WRITE,

		/**
		 * A Lua script execution.
		 */
		LUA,

		/**
		 * A pipelined batch.
		 */
		PIPELINE,

		/**
		 * A multi-key operation that was split across slots or nodes.
		 */
		MULTI_KEY_SPLIT,

		/**
		 * A write through a dedicated dedupe API with a server-side dedupe record.
		 */
		DEDUP_WRITE

	}

	/**
	 * Decide whether an attempt that failed may be followed by another attempt.
	 * @param category the operation category
	 * @param settings the effective retry settings
	 * @param classification how the failure relates to dispatch
	 * @param dedupeRecordExists whether a server-side dedupe record for this token is
	 * confirmed to exist (only meaningful for {@link CommandCategory#DEDUP_WRITE
	 * DEDUP_WRITE})
	 * @return true when another attempt is allowed
	 */
	public static boolean mayRetry(CommandCategory category, RetrySettings settings,
			FailureClassification classification, boolean dedupeRecordExists) {
		if (!settings.isRetryEnabled() || classification == FailureClassification.RESULT_UNKNOWN) {
			return false;
		}
		switch (category) {
			case PLAIN_READ:
				return true;
			case PLAIN_WRITE:
				// only a provable never-sent failure may be retried
				return true;
			case DEDUP_WRITE:
				return dedupeRecordExists;
			default:
				// NX_OR_TTL_WRITE, LUA, PIPELINE, MULTI_KEY_SPLIT: never
				return false;
		}
	}

}

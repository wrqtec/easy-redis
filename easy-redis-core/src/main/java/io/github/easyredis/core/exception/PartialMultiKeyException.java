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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Raised when a multi-key write completed only partially. The per-key outcomes are
 * attached so callers can reconcile; the framework never replays the whole batch
 * automatically because that would duplicate the keys that already succeeded.
 *
 * @author Easy Redis contributors
 */
public class PartialMultiKeyException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Outcome of one key in a multi-key operation.
	 */
	public enum KeyOutcome {

		/**
		 * The key was applied successfully.
		 */
		SUCCESS,

		/**
		 * The key was definitely not applied (rejected before sending).
		 */
		NOT_SENT,

		/**
		 * The key may or may not have been applied.
		 */
		UNKNOWN

	}

	private final Map<String, KeyOutcome> outcomes;

	/**
	 * Create a partial-success exception.
	 * @param instanceName the instance at fault
	 * @param outcomes per-key outcome by key <em>pattern or hash</em>, never raw
	 * sensitive key material; the caller is responsible for sanitization
	 * @param cause the underlying failure, may be {@code null}
	 */
	public PartialMultiKeyException(String instanceName, Map<String, KeyOutcome> outcomes, Throwable cause) {
		super(EasyRedisErrorCode.PARTIAL_SUCCESS, instanceName, "Multi-key operation completed partially: "
				+ summarize(outcomes) + "; reconcile individually, the batch is never replayed automatically", cause);
		this.outcomes = Collections.unmodifiableMap(new LinkedHashMap<>(outcomes));
	}

	private static String summarize(Map<String, KeyOutcome> outcomes) {
		int success = 0;
		int notSent = 0;
		int unknown = 0;
		for (KeyOutcome outcome : outcomes.values()) {
			switch (outcome) {
				case SUCCESS:
					success++;
					break;
				case NOT_SENT:
					notSent++;
					break;
				default:
					unknown++;
			}
		}
		return success + " succeeded, " + notSent + " not sent, " + unknown + " unknown";
	}

	/**
	 * Return per-key outcomes.
	 * @return immutable map of sanitized key identifier to outcome
	 */
	public Map<String, KeyOutcome> getOutcomes() {
		return this.outcomes;
	}

}

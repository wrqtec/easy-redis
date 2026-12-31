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

import io.github.easyredis.core.exception.BackpressureTimeoutException;
import io.github.easyredis.core.exception.ConnectionAcquisitionException;
import io.github.easyredis.core.exception.DisconnectedException;
import io.github.easyredis.core.exception.QueueFullException;
import io.github.easyredis.core.exception.RedisCommandTimeoutException;
import io.github.easyredis.core.exception.RedisConnectionException;
import io.github.easyredis.core.exception.ResultUnknownException;

/**
 * Classifies failures for the retry matrix. The classifier is deliberately conservative:
 * anything that is not provably "never sent" is
 * {@link FailureClassification#RESULT_UNKNOWN RESULT_UNKNOWN}.
 *
 * <p>
 * Mapping rules:
 * <ul>
 * <li>{@link QueueFullException}, {@link BackpressureTimeoutException},
 * {@link DisconnectedException} — the call was rejected before any command was
 * constructed, so it provably never reached the server.</li>
 * <li>{@link ConnectionAcquisitionException} — the dedicated subtype proving the failure
 * happened while acquiring a connection, before anything was sent.</li>
 * <li>Any other {@link RedisConnectionException} — may have happened mid-flight; never
 * replay.</li>
 * <li>{@link RedisCommandTimeoutException}, {@link ResultUnknownException} and every
 * other throwable — the command may have been applied; never replay.</li>
 * </ul>
 *
 * @author Easy Redis contributors
 */
public final class FailureClassifier {

	private FailureClassifier() {
	}

	/**
	 * Classify a failure.
	 * @param failure the throwable raised by one attempt
	 * @return the classification, never {@code null}
	 */
	public static FailureClassification classify(Throwable failure) {
		if (failure instanceof QueueFullException || failure instanceof BackpressureTimeoutException
				|| failure instanceof DisconnectedException) {
			return FailureClassification.FAILED_BEFORE_SEND;
		}
		if (failure instanceof ResultUnknownException || failure instanceof RedisCommandTimeoutException) {
			return FailureClassification.RESULT_UNKNOWN;
		}
		if (failure instanceof ConnectionAcquisitionException) {
			// the subtype is the explicit proof that nothing was ever sent
			return FailureClassification.FAILED_BEFORE_SEND;
		}
		if (failure instanceof RedisConnectionException) {
			// every other connection failure may have happened mid-flight
			return FailureClassification.RESULT_UNKNOWN;
		}
		return FailureClassification.RESULT_UNKNOWN;
	}

}

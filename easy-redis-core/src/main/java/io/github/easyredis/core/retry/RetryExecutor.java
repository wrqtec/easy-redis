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

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import io.github.easyredis.core.exception.ResultUnknownException;
import io.github.easyredis.core.retry.RetryMatrix.CommandCategory;

/**
 * Executes an operation under the retry matrix. Every attempt shares one absolute
 * deadline computed up front; waits between attempts use capped exponential backoff with
 * full jitter and are bounded by the remaining deadline. A
 * {@link FailureClassification#RESULT_UNKNOWN RESULT_UNKNOWN} failure is wrapped in
 * {@link ResultUnknownException} and never replayed.
 *
 * @author Easy Redis contributors
 */
public final class RetryExecutor {

	private final String instanceName;

	/**
	 * Create an executor bound to an instance name used in exception messages.
	 * @param instanceName the owning instance
	 */
	public RetryExecutor(String instanceName) {
		this.instanceName = instanceName;
	}

	/**
	 * Run an operation with at most {@code settings.getMaxAttempts()} attempts.
	 * @param operation a short operation label for exception messages (never contains key
	 * material)
	 * @param category the operation category for the retry matrix
	 * @param settings the effective retry settings
	 * @param attempt one attempt; invoked again only when the matrix allows it
	 * @param <T> result type
	 * @return the first successful attempt's result
	 */
	public <T> T execute(String operation, CommandCategory category, RetrySettings settings, Supplier<T> attempt) {
		return execute(operation, category, settings, attempt, false);
	}

	/**
	 * Run an operation, declaring whether a server-side dedupe record exists (only
	 * consulted for {@link CommandCategory#DEDUP_WRITE DEDUP_WRITE}).
	 * @param operation a short operation label for exception messages
	 * @param category the operation category for the retry matrix
	 * @param settings the effective retry settings
	 * @param attempt one attempt
	 * @param dedupeRecordExists whether the dedupe record is confirmed to exist
	 * @param <T> result type
	 * @return the first successful attempt's result
	 */
	public <T> T execute(String operation, CommandCategory category, RetrySettings settings, Supplier<T> attempt,
			boolean dedupeRecordExists) {
		int maxAttempts = settings.getMaxAttempts();
		if (maxAttempts == 1) {
			try {
				return attempt.get();
			}
			catch (RuntimeException failure) {
				throw singleAttemptFailure(operation, failure);
			}
		}
		long deadlineNanos = System.nanoTime() + settings.getTotalDeadline().toNanos();
		long backoffNanos = settings.getInitialBackoff().toNanos();
		long maxBackoffNanos = settings.getMaxBackoff().toNanos();
		double multiplier = settings.getBackoffMultiplier();
		for (int attemptNumber = 1;; attemptNumber++) {
			try {
				return attempt.get();
			}
			catch (RuntimeException failure) {
				if (failure instanceof ResultUnknownException) {
					// never replay and never double-wrap an already-classified unknown
					// result
					throw failure;
				}
				FailureClassification classification = FailureClassifier.classify(failure);
				if (classification == FailureClassification.RESULT_UNKNOWN) {
					throw new ResultUnknownException(this.instanceName,
							operation + " failed after dispatch; the result is unknown and it was not replayed",
							failure);
				}
				boolean attemptsRemain = attemptNumber < maxAttempts;
				if (!attemptsRemain || !RetryMatrix.mayRetry(category, settings, classification, dedupeRecordExists)) {
					throw failure;
				}
				long remainingNanos = deadlineNanos - System.nanoTime();
				if (remainingNanos <= 0) {
					throw failure;
				}
				sleepBounded(jitter(backoffNanos), remainingNanos, failure);
				backoffNanos = nextBackoff(backoffNanos, maxBackoffNanos, multiplier);
			}
		}
	}

	private RuntimeException singleAttemptFailure(String operation, RuntimeException failure) {
		if (failure instanceof ResultUnknownException) {
			return failure;
		}
		if (FailureClassifier.classify(failure) == FailureClassification.RESULT_UNKNOWN) {
			return new ResultUnknownException(this.instanceName,
					operation + " failed after dispatch; the result is unknown and it was not replayed", failure);
		}
		return failure;
	}

	private static long jitter(long backoffNanos) {
		if (backoffNanos <= 0) {
			return 0;
		}
		return ThreadLocalRandom.current().nextLong(backoffNanos + 1);
	}

	private static long nextBackoff(long backoffNanos, long maxBackoffNanos, double multiplier) {
		double next = backoffNanos * multiplier;
		if (next >= maxBackoffNanos) {
			return maxBackoffNanos;
		}
		return Math.max((long) next, backoffNanos);
	}

	private static void sleepBounded(long sleepNanos, long remainingNanos, RuntimeException failure) {
		long nanos = Math.min(sleepNanos, remainingNanos);
		if (nanos <= 0) {
			return;
		}
		try {
			Thread.sleep(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw failure;
		}
	}

}

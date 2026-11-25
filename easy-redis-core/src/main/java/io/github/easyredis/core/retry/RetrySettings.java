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

import java.time.Duration;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Immutable retry settings. Retrying is <b>off by default</b> ({@code maxAttempts = 1}).
 * When reads opt in to limited retries, every attempt shares one absolute deadline —
 * retries never extend the caller's total latency budget — and waits use capped
 * exponential backoff with jitter.
 *
 * @author Easy Redis contributors
 */
public final class RetrySettings {

	/**
	 * Default attempt count: execute once, never retry.
	 */
	public static final int DEFAULT_MAX_ATTEMPTS = 1;

	/**
	 * Default shared deadline used when retries are enabled.
	 */
	public static final Duration DEFAULT_TOTAL_DEADLINE = Duration.ofSeconds(1);

	/**
	 * Default first backoff between attempts.
	 */
	public static final Duration DEFAULT_INITIAL_BACKOFF = Duration.ofMillis(25);

	/**
	 * Default upper bound for a single backoff.
	 */
	public static final Duration DEFAULT_MAX_BACKOFF = Duration.ofMillis(500);

	/**
	 * Default backoff multiplier between attempts.
	 */
	public static final double DEFAULT_BACKOFF_MULTIPLIER = 2.0d;

	private static final RetrySettings DEFAULT = builder().build();

	private final int maxAttempts;

	private final Duration totalDeadline;

	private final Duration initialBackoff;

	private final Duration maxBackoff;

	private final double backoffMultiplier;

	private RetrySettings(Builder builder) {
		this.maxAttempts = builder.maxAttempts;
		this.totalDeadline = builder.totalDeadline;
		this.initialBackoff = builder.initialBackoff;
		this.maxBackoff = builder.maxBackoff;
		this.backoffMultiplier = builder.backoffMultiplier;
	}

	/**
	 * Return the default settings: no retries.
	 * @return the defaults
	 */
	public static RetrySettings defaults() {
		return DEFAULT;
	}

	/**
	 * Start a builder pre-initialized with defaults.
	 * @return a new builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Return whether any retry may happen at all.
	 * @return true when {@code maxAttempts > 1}
	 */
	public boolean isRetryEnabled() {
		return this.maxAttempts > 1;
	}

	/**
	 * Return the maximum attempts including the first one.
	 * @return max attempts, always {@code >= 1}
	 */
	public int getMaxAttempts() {
		return this.maxAttempts;
	}

	/**
	 * Return the absolute deadline shared by all attempts.
	 * @return the total deadline
	 */
	public Duration getTotalDeadline() {
		return this.totalDeadline;
	}

	/**
	 * Return the backoff before the second attempt.
	 * @return the initial backoff
	 */
	public Duration getInitialBackoff() {
		return this.initialBackoff;
	}

	/**
	 * Return the maximum backoff between two attempts.
	 * @return the max backoff
	 */
	public Duration getMaxBackoff() {
		return this.maxBackoff;
	}

	/**
	 * Return the multiplier applied to the backoff after each failed attempt.
	 * @return the multiplier, {@code >= 1}
	 */
	public double getBackoffMultiplier() {
		return this.backoffMultiplier;
	}

	/**
	 * Builder for {@link RetrySettings}.
	 */
	public static final class Builder {

		private int maxAttempts = DEFAULT_MAX_ATTEMPTS;

		private Duration totalDeadline = DEFAULT_TOTAL_DEADLINE;

		private Duration initialBackoff = DEFAULT_INITIAL_BACKOFF;

		private Duration maxBackoff = DEFAULT_MAX_BACKOFF;

		private double backoffMultiplier = DEFAULT_BACKOFF_MULTIPLIER;

		private Builder() {
		}

		/**
		 * Set the maximum attempts including the first one. Values above 1 enable
		 * retries; the retry matrix still decides which operations are eligible.
		 * @param maxAttempts must be {@code >= 1}
		 * @return this builder
		 */
		public Builder maxAttempts(int maxAttempts) {
			this.maxAttempts = maxAttempts;
			return this;
		}

		/**
		 * Set the absolute deadline shared by all attempts.
		 * @param totalDeadline must be positive
		 * @return this builder
		 */
		public Builder totalDeadline(Duration totalDeadline) {
			this.totalDeadline = totalDeadline;
			return this;
		}

		/**
		 * Set the backoff before the second attempt.
		 * @param initialBackoff must not be negative
		 * @return this builder
		 */
		public Builder initialBackoff(Duration initialBackoff) {
			this.initialBackoff = initialBackoff;
			return this;
		}

		/**
		 * Set the maximum backoff between two attempts.
		 * @param maxBackoff must be positive
		 * @return this builder
		 */
		public Builder maxBackoff(Duration maxBackoff) {
			this.maxBackoff = maxBackoff;
			return this;
		}

		/**
		 * Set the multiplier applied to the backoff after each failed attempt.
		 * @param backoffMultiplier must be {@code >= 1}
		 * @return this builder
		 */
		public Builder backoffMultiplier(double backoffMultiplier) {
			this.backoffMultiplier = backoffMultiplier;
			return this;
		}

		/**
		 * Build and validate.
		 * @return validated settings
		 */
		public RetrySettings build() {
			if (this.maxAttempts < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_RETRY,
						"retry.max-attempts must be >= 1, got " + this.maxAttempts);
			}
			if (this.totalDeadline == null || this.totalDeadline.isNegative() || this.totalDeadline.isZero()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_RETRY,
						"retry.total-deadline must be positive");
			}
			if (this.initialBackoff == null || this.initialBackoff.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_RETRY,
						"retry.initial-backoff must not be negative");
			}
			if (this.maxBackoff == null || this.maxBackoff.isNegative() || this.maxBackoff.isZero()
					|| this.maxBackoff.compareTo(this.initialBackoff) < 0) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_RETRY,
						"retry.max-backoff must be positive and >= retry.initial-backoff");
			}
			if (this.backoffMultiplier < 1.0d || Double.isNaN(this.backoffMultiplier)
					|| Double.isInfinite(this.backoffMultiplier)) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_RETRY,
						"retry.backoff-multiplier must be >= 1.0, got " + this.backoffMultiplier);
			}
			return new RetrySettings(this);
		}

	}

}

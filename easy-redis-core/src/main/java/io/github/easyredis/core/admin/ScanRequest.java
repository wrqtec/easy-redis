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

import java.time.Duration;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * A bounded SCAN request: the safe replacement for {@code KEYS}. Every request carries a
 * COUNT hint, a maximum number of batches (the scan budget) and an optional inter-batch
 * delay for rate limiting. Exhausting the budget fails explicitly — a scan never
 * truncates silently.
 *
 * @author Easy Redis contributors
 */
public final class ScanRequest {

	/**
	 * Default COUNT hint per batch.
	 */
	public static final int DEFAULT_COUNT = 100;

	/**
	 * Default maximum number of batches.
	 */
	public static final int DEFAULT_MAX_BATCHES = 1000;

	private final String matchPattern;

	private final int count;

	private final int maxBatches;

	private final Duration interBatchDelay;

	private ScanRequest(Builder builder) {
		this.matchPattern = builder.matchPattern;
		this.count = builder.count;
		this.maxBatches = builder.maxBatches;
		this.interBatchDelay = builder.interBatchDelay;
	}

	/**
	 * Start a builder. Without a match pattern the whole keyspace is scanned.
	 * @return a builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * The glob match pattern; null matches everything.
	 * @return the pattern or null
	 */
	public String getMatchPattern() {
		return this.matchPattern;
	}

	/**
	 * The COUNT hint per batch.
	 * @return the count, always positive
	 */
	public int getCount() {
		return this.count;
	}

	/**
	 * The maximum number of batches before the scan fails explicitly.
	 * @return the budget, always positive
	 */
	public int getMaxBatches() {
		return this.maxBatches;
	}

	/**
	 * The delay between batches for rate limiting; zero means no delay.
	 * @return the delay, never null
	 */
	public Duration getInterBatchDelay() {
		return this.interBatchDelay;
	}

	/**
	 * Builder for {@link ScanRequest}.
	 */
	public static final class Builder {

		private String matchPattern;

		private int count = DEFAULT_COUNT;

		private int maxBatches = DEFAULT_MAX_BATCHES;

		private Duration interBatchDelay = Duration.ZERO;

		private Builder() {
		}

		/**
		 * Set the glob match pattern.
		 * @param matchPattern the pattern; null matches everything
		 * @return this builder
		 */
		public Builder match(String matchPattern) {
			this.matchPattern = matchPattern;
			return this;
		}

		/**
		 * Set the COUNT hint per batch.
		 * @param count the count, must be positive
		 * @return this builder
		 */
		public Builder count(int count) {
			if (count <= 0) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY, null,
						"scan count must be positive", null);
			}
			this.count = count;
			return this;
		}

		/**
		 * Set the maximum number of batches.
		 * @param maxBatches the budget, must be positive
		 * @return this builder
		 */
		public Builder maxBatches(int maxBatches) {
			if (maxBatches <= 0) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY, null,
						"scan max batches must be positive", null);
			}
			this.maxBatches = maxBatches;
			return this;
		}

		/**
		 * Set the inter-batch delay for rate limiting.
		 * @param interBatchDelay the delay, must not be negative
		 * @return this builder
		 */
		public Builder interBatchDelay(Duration interBatchDelay) {
			if (interBatchDelay == null || interBatchDelay.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT, null,
						"scan inter-batch delay must not be negative", null);
			}
			this.interBatchDelay = interBatchDelay;
			return this;
		}

		/**
		 * Build the immutable request.
		 * @return the request
		 */
		public ScanRequest build() {
			return new ScanRequest(this);
		}

	}

}

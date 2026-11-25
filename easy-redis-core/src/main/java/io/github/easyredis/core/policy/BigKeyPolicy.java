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
package io.github.easyredis.core.policy;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Immutable BigKey policy of an instance. Strings are guarded by a byte threshold
 * (default 512 KiB); collections are guarded by an element-count threshold used by the
 * Ops layer for sampling and paged reads (default 8192). Violations either warn through
 * {@link BigKeyWarningListener} or reject with
 * {@link io.github.easyredis.core.exception.BigKeyRejectedException}. Full keys never
 * reach logs or listeners — only masked forms.
 *
 * @author Easy Redis contributors
 */
public final class BigKeyPolicy {

	/**
	 * Default String byte threshold: 512 KiB.
	 */
	public static final long DEFAULT_STRING_THRESHOLD_BYTES = 512L * 1024L;

	/**
	 * Default collection element-count warning threshold.
	 */
	public static final long DEFAULT_COLLECTION_ELEMENT_THRESHOLD = 8192L;

	private final BigKeyMode mode;

	private final long stringThresholdBytes;

	private final long collectionElementThreshold;

	private BigKeyPolicy(Builder builder) {
		this.mode = builder.mode;
		this.stringThresholdBytes = builder.stringThresholdBytes;
		this.collectionElementThreshold = builder.collectionElementThreshold;
	}

	/**
	 * Start a builder with the defaults ({@code WARN}, 512 KiB, 8192 elements).
	 * @return a builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Return the default policy ({@code WARN}).
	 * @return a policy with default values
	 */
	public static BigKeyPolicy defaults() {
		return builder().build();
	}

	/**
	 * The reaction mode.
	 * @return the mode, never null
	 */
	public BigKeyMode getMode() {
		return this.mode;
	}

	/**
	 * The String byte threshold.
	 * @return threshold in bytes, always positive
	 */
	public long getStringThresholdBytes() {
		return this.stringThresholdBytes;
	}

	/**
	 * The collection element-count threshold.
	 * @return threshold, always positive
	 */
	public long getCollectionElementThreshold() {
		return this.collectionElementThreshold;
	}

	/**
	 * Builder for {@link BigKeyPolicy}.
	 */
	public static final class Builder {

		private BigKeyMode mode = BigKeyMode.WARN;

		private long stringThresholdBytes = DEFAULT_STRING_THRESHOLD_BYTES;

		private long collectionElementThreshold = DEFAULT_COLLECTION_ELEMENT_THRESHOLD;

		private Builder() {
		}

		/**
		 * Set the reaction mode.
		 * @param mode the mode, must not be null
		 * @return this builder
		 */
		public Builder mode(BigKeyMode mode) {
			if (mode == null) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, null,
						"big-key mode must not be null", null);
			}
			this.mode = mode;
			return this;
		}

		/**
		 * Set the String byte threshold.
		 * @param stringThresholdBytes threshold in bytes, must be positive
		 * @return this builder
		 */
		public Builder stringThresholdBytes(long stringThresholdBytes) {
			if (stringThresholdBytes <= 0) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY, null,
						"big-key string threshold must be positive", null);
			}
			this.stringThresholdBytes = stringThresholdBytes;
			return this;
		}

		/**
		 * Set the collection element-count threshold.
		 * @param collectionElementThreshold threshold, must be positive
		 * @return this builder
		 */
		public Builder collectionElementThreshold(long collectionElementThreshold) {
			if (collectionElementThreshold <= 0) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY, null,
						"big-key collection element threshold must be positive", null);
			}
			this.collectionElementThreshold = collectionElementThreshold;
			return this;
		}

		/**
		 * Build the immutable policy.
		 * @return the policy
		 */
		public BigKeyPolicy build() {
			return new BigKeyPolicy(this);
		}

	}

}

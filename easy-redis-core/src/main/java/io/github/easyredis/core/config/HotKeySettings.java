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
package io.github.easyredis.core.config;

import java.time.Duration;

/**
 * Bounded hot-key sampling configuration. Sampling is disabled by default. When enabled,
 * a caller-provided HMAC secret is mandatory; raw keys are never retained by the
 * detector.
 *
 * @author Easy Redis contributors
 */
public final class HotKeySettings {

	private final boolean enabled;

	private final double sampleRate;

	private final Duration window;

	private final int maxTrackedKeysPerBucket;

	private final int topN;

	private final long minSampleCount;

	private final char[] hmacSecret;

	private HotKeySettings(Builder builder) {
		this.enabled = builder.enabled;
		this.sampleRate = builder.sampleRate;
		this.window = builder.window;
		this.maxTrackedKeysPerBucket = builder.maxTrackedKeysPerBucket;
		this.topN = builder.topN;
		this.minSampleCount = builder.minSampleCount;
		this.hmacSecret = builder.hmacSecret.clone();
	}

	/**
	 * @return disabled defaults: 1% sampling, ten-second window, 1024 tracked keys per
	 * bucket, Top 20 and five minimum samples
	 */
	public static HotKeySettings defaults() {
		return builder().build();
	}

	/**
	 * @return a settings builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * @return whether hot-key sampling is enabled
	 */
	public boolean isEnabled() {
		return this.enabled;
	}

	/**
	 * @return uniform sampling rate in {@code (0, 1]}
	 */
	public double getSampleRate() {
		return this.sampleRate;
	}

	/**
	 * @return sliding-window duration
	 */
	public Duration getWindow() {
		return this.window;
	}

	/**
	 * @return maximum distinct HMAC identities in each of the ten time buckets
	 */
	public int getMaxTrackedKeysPerBucket() {
		return this.maxTrackedKeysPerBucket;
	}

	/**
	 * @return maximum entries returned by a snapshot
	 */
	public int getTopN() {
		return this.topN;
	}

	/**
	 * @return minimum sampled observations required for a TopN entry
	 */
	public long getMinSampleCount() {
		return this.minSampleCount;
	}

	/**
	 * Return a copy of the HMAC secret. Callers must not log the returned value.
	 * @return a defensive copy, empty when sampling is disabled without a secret
	 */
	public char[] getHmacSecret() {
		return this.hmacSecret.clone();
	}

	/** Builder for {@link HotKeySettings}. */
	public static final class Builder {

		private boolean enabled;

		private double sampleRate = 0.01;

		private Duration window = Duration.ofSeconds(10);

		private int maxTrackedKeysPerBucket = 1024;

		private int topN = 20;

		private long minSampleCount = 5;

		private char[] hmacSecret = new char[0];

		/**
		 * @param enabled whether to sample keyed commands @return this builder
		 */
		public Builder enabled(boolean enabled) {
			this.enabled = enabled;
			return this;
		}

		/**
		 * @param sampleRate uniform rate in {@code (0, 1]} @return this builder
		 */
		public Builder sampleRate(double sampleRate) {
			this.sampleRate = sampleRate;
			return this;
		}

		/**
		 * @param window sliding-window duration, at least ten milliseconds @return this
		 * builder
		 */
		public Builder window(Duration window) {
			this.window = window;
			return this;
		}

		/**
		 * @param maxTrackedKeysPerBucket positive per-bucket bound @return this builder
		 */
		public Builder maxTrackedKeysPerBucket(int maxTrackedKeysPerBucket) {
			this.maxTrackedKeysPerBucket = maxTrackedKeysPerBucket;
			return this;
		}

		/**
		 * @param topN positive snapshot size bound, at most 100 @return this builder
		 */
		public Builder topN(int topN) {
			this.topN = topN;
			return this;
		}

		/**
		 * @param minSampleCount non-negative TopN admission threshold @return this
		 * builder
		 */
		public Builder minSampleCount(long minSampleCount) {
			this.minSampleCount = minSampleCount;
			return this;
		}

		/**
		 * @param hmacSecret secret of at least 16 characters when enabled @return this
		 * builder
		 */
		public Builder hmacSecret(char[] hmacSecret) {
			this.hmacSecret = (hmacSecret != null) ? hmacSecret.clone() : new char[0];
			return this;
		}

		/**
		 * Validate and build settings.
		 * @return immutable settings
		 */
		public HotKeySettings build() {
			if (Double.isNaN(this.sampleRate) || this.sampleRate <= 0 || this.sampleRate > 1) {
				throw new IllegalArgumentException("hot-key sample-rate must be in (0, 1]");
			}
			if (this.window == null || this.window.isNegative() || this.window.isZero()
					|| this.window.toMillis() < 10) {
				throw new IllegalArgumentException("hot-key window must be at least 10 ms");
			}
			if (this.maxTrackedKeysPerBucket <= 0) {
				throw new IllegalArgumentException("hot-key max-tracked-keys-per-bucket must be positive");
			}
			if (this.topN <= 0 || this.topN > 100) {
				throw new IllegalArgumentException("hot-key top-n must be between 1 and 100");
			}
			if (this.minSampleCount < 0) {
				throw new IllegalArgumentException("hot-key min-sample-count must not be negative");
			}
			if (this.enabled && this.hmacSecret.length < 16) {
				throw new IllegalArgumentException(
						"hot-key hmac-secret must contain at least 16 characters when sampling is enabled");
			}
			return new HotKeySettings(this);
		}

	}

}

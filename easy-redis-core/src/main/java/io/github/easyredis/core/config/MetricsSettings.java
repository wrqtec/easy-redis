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

/**
 * Metrics configuration for one instance. Metrics are always safe to leave enabled: when
 * no {@code MeterRegistry} is supplied by the Boot layer every recording is a no-op and
 * the core runtime never depends on Micrometer being present.
 *
 * <p>
 * Percentile histograms are enabled by default because the design contract requires P99
 * to come from a real histogram (server-side {@code histogram_quantile}), never from a
 * client-side percentile estimate. Disabling them saves memory at the cost of losing
 * percentile support.
 *
 * @author Easy Redis contributors
 * @see io.github.easyredis.core.metrics.EasyRedisMeters
 */
public final class MetricsSettings {

	private static final MetricsSettings DEFAULTS = builder().build();

	private final boolean enabled;

	private final boolean percentileHistogram;

	private MetricsSettings(Builder builder) {
		this.enabled = builder.enabled;
		this.percentileHistogram = builder.percentileHistogram;
	}

	/**
	 * @return the shared defaults: enabled with percentile histograms
	 */
	public static MetricsSettings defaults() {
		return DEFAULTS;
	}

	/**
	 * @return a builder pre-filled with the defaults
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * @return whether command metrics are recorded at all
	 */
	public boolean isEnabled() {
		return this.enabled;
	}

	/**
	 * @return whether command timers publish percentile histograms
	 */
	public boolean isPercentileHistogram() {
		return this.percentileHistogram;
	}

	/**
	 * Builder for {@link MetricsSettings}.
	 */
	public static final class Builder {

		private boolean enabled = true;

		private boolean percentileHistogram = true;

		private Builder() {
		}

		/**
		 * @param enabled whether metrics are recorded
		 * @return this builder
		 */
		public Builder enabled(boolean enabled) {
			this.enabled = enabled;
			return this;
		}

		/**
		 * @param percentileHistogram whether timers publish percentile histograms
		 * @return this builder
		 */
		public Builder percentileHistogram(boolean percentileHistogram) {
			this.percentileHistogram = percentileHistogram;
			return this;
		}

		/**
		 * @return the immutable settings
		 */
		public MetricsSettings build() {
			return new MetricsSettings(this);
		}

	}

}

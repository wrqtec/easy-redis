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

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Immutable Cluster-mode settings. Periodic topology refresh is a backstop only: it
 * shrinks but never eliminates the failover window during which a client may still talk
 * to an old master.
 *
 * @author Easy Redis contributors
 */
public final class ClusterSettings {

	/**
	 * Default maximum MOVED/ASK redirects followed per command.
	 */
	public static final int DEFAULT_MAX_REDIRECTS = 5;

	/**
	 * Default periodic topology refresh interval.
	 */
	public static final Duration DEFAULT_TOPOLOGY_REFRESH = Duration.ofSeconds(30);

	private static final ClusterSettings DEFAULT = builder().build();

	private final int maxRedirects;

	private final Duration topologyRefreshPeriod;

	private final boolean adaptiveRefreshEnabled;

	private final CrossSlotPolicy crossSlotPolicy;

	private ClusterSettings(Builder builder) {
		this.maxRedirects = builder.maxRedirects;
		this.topologyRefreshPeriod = builder.topologyRefreshPeriod;
		this.adaptiveRefreshEnabled = builder.adaptiveRefreshEnabled;
		this.crossSlotPolicy = builder.crossSlotPolicy;
	}

	/**
	 * Return the default settings.
	 * @return the defaults
	 */
	public static ClusterSettings defaults() {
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
	 * Return the maximum redirects followed per command.
	 * @return max redirects
	 */
	public int getMaxRedirects() {
		return this.maxRedirects;
	}

	/**
	 * Return the periodic topology refresh interval.
	 * @return refresh period
	 */
	public Duration getTopologyRefreshPeriod() {
		return this.topologyRefreshPeriod;
	}

	/**
	 * Whether adaptive refresh (triggered by MOVED/ASK/persistent failures) is enabled.
	 * @return {@code true} when enabled
	 */
	public boolean isAdaptiveRefreshEnabled() {
		return this.adaptiveRefreshEnabled;
	}

	/**
	 * Return the cross-slot policy for multi-key commands. Defaults to
	 * {@link CrossSlotPolicy#STRICT STRICT}: fan-out is opt-in.
	 * @return the cross-slot policy
	 */
	public CrossSlotPolicy getCrossSlotPolicy() {
		return this.crossSlotPolicy;
	}

	/**
	 * Builder for {@link ClusterSettings}.
	 */
	public static final class Builder {

		private int maxRedirects = DEFAULT_MAX_REDIRECTS;

		private Duration topologyRefreshPeriod = DEFAULT_TOPOLOGY_REFRESH;

		private boolean adaptiveRefreshEnabled = true;

		private CrossSlotPolicy crossSlotPolicy = CrossSlotPolicy.STRICT;

		private Builder() {
		}

		/**
		 * Set max redirects.
		 * @param maxRedirects must be positive
		 * @return this builder
		 */
		public Builder maxRedirects(int maxRedirects) {
			this.maxRedirects = maxRedirects;
			return this;
		}

		/**
		 * Set the periodic topology refresh interval.
		 * @param topologyRefreshPeriod must be positive
		 * @return this builder
		 */
		public Builder topologyRefreshPeriod(Duration topologyRefreshPeriod) {
			this.topologyRefreshPeriod = topologyRefreshPeriod;
			return this;
		}

		/**
		 * Enable or disable adaptive (event-triggered) topology refresh.
		 * @param adaptiveRefreshEnabled the flag
		 * @return this builder
		 */
		public Builder adaptiveRefreshEnabled(boolean adaptiveRefreshEnabled) {
			this.adaptiveRefreshEnabled = adaptiveRefreshEnabled;
			return this;
		}

		/**
		 * Set the cross-slot policy for multi-key commands.
		 * @param crossSlotPolicy the policy, {@code null} means
		 * {@link CrossSlotPolicy#STRICT STRICT}
		 * @return this builder
		 */
		public Builder crossSlotPolicy(CrossSlotPolicy crossSlotPolicy) {
			this.crossSlotPolicy = (crossSlotPolicy != null) ? crossSlotPolicy : CrossSlotPolicy.STRICT;
			return this;
		}

		/**
		 * Build and validate.
		 * @return validated settings
		 */
		public ClusterSettings build() {
			if (this.maxRedirects < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
						"cluster.max-redirects must be >= 1, got " + this.maxRedirects);
			}
			if (this.topologyRefreshPeriod == null || this.topologyRefreshPeriod.isNegative()
					|| this.topologyRefreshPeriod.isZero()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"cluster.topology-refresh must be positive");
			}
			return new ClusterSettings(this);
		}

	}

}

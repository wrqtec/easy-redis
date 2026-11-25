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
 * Immutable health-check tuning for one instance (design §12). The probe timeout bounds
 * every single probe so a hung Redis can never block a health call, and the cache TTL
 * rate-limits probes so frequent actuator scrapes do not hammer the server.
 *
 * @author Easy Redis contributors
 */
public final class HealthCheckSettings {

	/**
	 * Default per-probe timeout (500 milliseconds).
	 */
	public static final Duration DEFAULT_PROBE_TIMEOUT = Duration.ofMillis(500);

	/**
	 * Default result cache TTL (2 seconds).
	 */
	public static final Duration DEFAULT_CACHE_TTL = Duration.ofSeconds(2);

	private static final HealthCheckSettings DEFAULT = builder().build();

	private final Duration probeTimeout;

	private final Duration cacheTtl;

	private HealthCheckSettings(Builder builder) {
		this.probeTimeout = builder.probeTimeout;
		this.cacheTtl = builder.cacheTtl;
	}

	/**
	 * Return the default settings.
	 * @return the defaults
	 */
	public static HealthCheckSettings defaults() {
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
	 * Return the maximum time one probe may take.
	 * @return the probe timeout
	 */
	public Duration getProbeTimeout() {
		return this.probeTimeout;
	}

	/**
	 * Return how long a probe result is reused before a new probe is issued.
	 * @return the cache TTL
	 */
	public Duration getCacheTtl() {
		return this.cacheTtl;
	}

	/**
	 * Builder for {@link HealthCheckSettings}.
	 */
	public static final class Builder {

		private Duration probeTimeout = DEFAULT_PROBE_TIMEOUT;

		private Duration cacheTtl = DEFAULT_CACHE_TTL;

		private Builder() {
		}

		/**
		 * Set the maximum time one probe may take.
		 * @param probeTimeout must be a positive duration
		 * @return this builder
		 */
		public Builder probeTimeout(Duration probeTimeout) {
			this.probeTimeout = probeTimeout;
			return this;
		}

		/**
		 * Set how long a probe result is reused before a new probe is issued.
		 * @param cacheTtl must not be negative; zero disables caching
		 * @return this builder
		 */
		public Builder cacheTtl(Duration cacheTtl) {
			this.cacheTtl = cacheTtl;
			return this;
		}

		/**
		 * Build and validate.
		 * @return validated settings
		 */
		public HealthCheckSettings build() {
			if (this.probeTimeout == null || this.probeTimeout.isZero() || this.probeTimeout.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"health-check.probe-timeout must be a positive duration");
			}
			if (this.cacheTtl == null || this.cacheTtl.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"health-check.cache-ttl must not be negative");
			}
			return new HealthCheckSettings(this);
		}

	}

}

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
 * Immutable graceful-shutdown tuning for one instance (design §14, ER-133). The drain
 * timeout is the only budget the shutdown coordinator enforces between stop-accepting and
 * force-completion; it must be coordinated with the platform's
 * {@code terminationGracePeriodSeconds} and is never silently unbounded.
 *
 * @author Easy Redis contributors
 */
public final class ShutdownSettings {

	/**
	 * Default drain timeout (30 seconds).
	 */
	public static final Duration DEFAULT_DRAIN_TIMEOUT = Duration.ofSeconds(30);

	private static final ShutdownSettings DEFAULT = builder().build();

	private final Duration drainTimeout;

	private ShutdownSettings(Builder builder) {
		this.drainTimeout = builder.drainTimeout;
	}

	/**
	 * Return the default settings.
	 * @return the defaults
	 */
	public static ShutdownSettings defaults() {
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
	 * Return the maximum time admitted work is allowed to finish before the shutdown
	 * force-completes. {@link Duration#ZERO ZERO} means no waiting at all.
	 * @return the drain timeout
	 */
	public Duration getDrainTimeout() {
		return this.drainTimeout;
	}

	/**
	 * Builder for {@link ShutdownSettings}.
	 */
	public static final class Builder {

		private Duration drainTimeout = DEFAULT_DRAIN_TIMEOUT;

		/**
		 * Set the drain timeout.
		 * @param drainTimeout non-negative duration
		 * @return this builder
		 */
		public Builder drainTimeout(Duration drainTimeout) {
			this.drainTimeout = drainTimeout;
			return this;
		}

		/**
		 * Build and validate the settings.
		 * @return validated immutable settings
		 */
		public ShutdownSettings build() {
			if (this.drainTimeout == null || this.drainTimeout.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
						"shutdown drain timeout must not be null or negative");
			}
			return new ShutdownSettings(this);
		}

	}

}

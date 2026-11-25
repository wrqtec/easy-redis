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
 * Immutable settings for Lettuce {@code ClientResources} ownership. Event loops are
 * always bounded — never sized to "unlimited" — and shut down with a bounded quiet period
 * and timeout so close paths cannot hang or leak.
 *
 * @author Easy Redis contributors
 */
public final class ClientResourcesSettings {

	/**
	 * Default number of Netty IO threads.
	 */
	public static final int DEFAULT_IO_THREADS = 4;

	/**
	 * Default number of computation (event bus) threads.
	 */
	public static final int DEFAULT_COMPUTATION_THREADS = 4;

	private static final Duration DEFAULT_SHUTDOWN_QUIET_PERIOD = Duration.ZERO;

	private static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(5);

	private static final ClientResourcesSettings DEFAULT = builder().build();

	private final int ioThreads;

	private final int computationThreads;

	private final Duration shutdownQuietPeriod;

	private final Duration shutdownTimeout;

	private ClientResourcesSettings(Builder builder) {
		this.ioThreads = builder.ioThreads;
		this.computationThreads = builder.computationThreads;
		this.shutdownQuietPeriod = builder.shutdownQuietPeriod;
		this.shutdownTimeout = builder.shutdownTimeout;
	}

	/**
	 * Return the default settings.
	 * @return the defaults
	 */
	public static ClientResourcesSettings defaults() {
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
	 * Return the number of Netty IO threads for internally created resources.
	 * @return IO threads
	 */
	public int getIoThreads() {
		return this.ioThreads;
	}

	/**
	 * Return the number of event bus computation threads for internally created
	 * resources.
	 * @return computation threads
	 */
	public int getComputationThreads() {
		return this.computationThreads;
	}

	/**
	 * Return the shutdown quiet period for internally created resources.
	 * @return quiet period
	 */
	public Duration getShutdownQuietPeriod() {
		return this.shutdownQuietPeriod;
	}

	/**
	 * Return the bounded shutdown timeout for internally created resources.
	 * @return shutdown timeout
	 */
	public Duration getShutdownTimeout() {
		return this.shutdownTimeout;
	}

	/**
	 * Builder for {@link ClientResourcesSettings}.
	 */
	public static final class Builder {

		private int ioThreads = DEFAULT_IO_THREADS;

		private int computationThreads = DEFAULT_COMPUTATION_THREADS;

		private Duration shutdownQuietPeriod = DEFAULT_SHUTDOWN_QUIET_PERIOD;

		private Duration shutdownTimeout = DEFAULT_SHUTDOWN_TIMEOUT;

		private Builder() {
		}

		/**
		 * Set the number of Netty IO threads.
		 * @param ioThreads must be positive
		 * @return this builder
		 */
		public Builder ioThreads(int ioThreads) {
			this.ioThreads = ioThreads;
			return this;
		}

		/**
		 * Set the number of computation threads.
		 * @param computationThreads must be positive
		 * @return this builder
		 */
		public Builder computationThreads(int computationThreads) {
			this.computationThreads = computationThreads;
			return this;
		}

		/**
		 * Set the shutdown quiet period.
		 * @param shutdownQuietPeriod must not be negative
		 * @return this builder
		 */
		public Builder shutdownQuietPeriod(Duration shutdownQuietPeriod) {
			this.shutdownQuietPeriod = shutdownQuietPeriod;
			return this;
		}

		/**
		 * Set the bounded shutdown timeout.
		 * @param shutdownTimeout must be positive
		 * @return this builder
		 */
		public Builder shutdownTimeout(Duration shutdownTimeout) {
			this.shutdownTimeout = shutdownTimeout;
			return this;
		}

		/**
		 * Build and validate.
		 * @return validated settings
		 */
		public ClientResourcesSettings build() {
			if (this.ioThreads < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"client-resources.io-threads must be >= 1, got " + this.ioThreads);
			}
			if (this.computationThreads < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"client-resources.computation-threads must be >= 1, got " + this.computationThreads);
			}
			if (this.shutdownQuietPeriod == null || this.shutdownQuietPeriod.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"client-resources.shutdown-quiet-period must not be negative");
			}
			if (this.shutdownTimeout == null || this.shutdownTimeout.isNegative() || this.shutdownTimeout.isZero()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"client-resources.shutdown-timeout must be positive");
			}
			return new ClientResourcesSettings(this);
		}

	}

}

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
 * Immutable settings for the dedicated connection pool serving blocking commands (BLPOP,
 * XREAD BLOCK) and exclusive-connection workloads (transactions, pipelines). Bounded by
 * construction; there is no "unlimited".
 *
 * @author Easy Redis contributors
 */
public final class PoolSettings {

	/**
	 * Default maximum pool size.
	 */
	public static final int DEFAULT_MAX_ACTIVE = 32;

	/**
	 * Default maximum idle connections.
	 */
	public static final int DEFAULT_MAX_IDLE = 16;

	/**
	 * Default minimum idle connections.
	 */
	public static final int DEFAULT_MIN_IDLE = 4;

	private static final Duration DEFAULT_MAX_WAIT = Duration.ofSeconds(1);

	private static final PoolSettings DEFAULT = builder().build();

	private final int maxActive;

	private final int maxIdle;

	private final int minIdle;

	private final Duration maxWait;

	private PoolSettings(Builder builder) {
		this.maxActive = builder.maxActive;
		this.maxIdle = builder.maxIdle;
		this.minIdle = builder.minIdle;
		this.maxWait = builder.maxWait;
	}

	/**
	 * Return the default settings.
	 * @return the defaults
	 */
	public static PoolSettings defaults() {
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
	 * Return the maximum number of pooled connections.
	 * @return max active
	 */
	public int getMaxActive() {
		return this.maxActive;
	}

	/**
	 * Return the maximum number of idle connections.
	 * @return max idle
	 */
	public int getMaxIdle() {
		return this.maxIdle;
	}

	/**
	 * Return the minimum number of idle connections kept warm.
	 * @return min idle
	 */
	public int getMinIdle() {
		return this.minIdle;
	}

	/**
	 * Return how long a caller waits for a pooled connection before failing fast.
	 * @return max wait
	 */
	public Duration getMaxWait() {
		return this.maxWait;
	}

	/**
	 * Builder for {@link PoolSettings}.
	 */
	public static final class Builder {

		private int maxActive = DEFAULT_MAX_ACTIVE;

		private int maxIdle = DEFAULT_MAX_IDLE;

		private int minIdle = DEFAULT_MIN_IDLE;

		private Duration maxWait = DEFAULT_MAX_WAIT;

		private Builder() {
		}

		/**
		 * Set max active connections.
		 * @param maxActive must be positive
		 * @return this builder
		 */
		public Builder maxActive(int maxActive) {
			this.maxActive = maxActive;
			return this;
		}

		/**
		 * Set max idle connections.
		 * @param maxIdle must be &gt;= 0
		 * @return this builder
		 */
		public Builder maxIdle(int maxIdle) {
			this.maxIdle = maxIdle;
			return this;
		}

		/**
		 * Set min idle connections.
		 * @param minIdle must be &gt;= 0
		 * @return this builder
		 */
		public Builder minIdle(int minIdle) {
			this.minIdle = minIdle;
			return this;
		}

		/**
		 * Set the borrow wait timeout.
		 * @param maxWait must be positive
		 * @return this builder
		 */
		public Builder maxWait(Duration maxWait) {
			this.maxWait = maxWait;
			return this;
		}

		/**
		 * Build and validate.
		 * @return validated settings
		 */
		public PoolSettings build() {
			if (this.maxActive < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"pool.max-active must be >= 1, got " + this.maxActive);
			}
			if (this.maxIdle < 0 || this.minIdle < 0) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"pool.max-idle and pool.min-idle must be >= 0");
			}
			if (this.minIdle > this.maxIdle) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"pool.min-idle (" + this.minIdle + ") must not exceed pool.max-idle (" + this.maxIdle + ')');
			}
			if (this.maxIdle > this.maxActive) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY, "pool.max-idle ("
						+ this.maxIdle + ") must not exceed pool.max-active (" + this.maxActive + ')');
			}
			if (this.maxWait == null || this.maxWait.isNegative() || this.maxWait.isZero()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"pool.max-wait must be positive");
			}
			return new PoolSettings(this);
		}

	}

}

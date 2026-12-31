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
 * Slow command log configuration for one instance. A command whose client-side latency
 * exceeds {@link #getThreshold() getThreshold} is reported to the bounded asynchronous
 * slow-log dispatcher and the {@code SlowCommandListener} SPI. Events contain the masked
 * key pattern or fingerprint only — never a complete key, never a value.
 *
 * <p>
 * The dispatcher is deliberately lossy under extreme load: the queue is bounded and
 * events are dropped (with an observable counter) rather than ever blocking or
 * unbounded-buffering a command path. A per-command minimum interval additionally
 * rate-limits repeats so a slow hot command cannot produce a log storm during an
 * incident.
 *
 * @author Easy Redis contributors
 */
public final class SlowLogSettings {

	/**
	 * Default slow command threshold: 50 ms of client-side latency.
	 */
	public static final Duration DEFAULT_THRESHOLD = Duration.ofMillis(50);

	/**
	 * Default bounded event queue capacity.
	 */
	public static final int DEFAULT_QUEUE_CAPACITY = 1024;

	/**
	 * Default minimum interval between two logged events of the same command.
	 */
	public static final Duration DEFAULT_MIN_INTERVAL = Duration.ofSeconds(10);

	private static final SlowLogSettings DEFAULTS = builder().build();

	private final boolean enabled;

	private final Duration threshold;

	private final double sampleRate;

	private final int queueCapacity;

	private final Duration minIntervalPerCommand;

	private SlowLogSettings(Builder builder) {
		this.enabled = builder.enabled;
		this.threshold = builder.threshold;
		this.sampleRate = builder.sampleRate;
		this.queueCapacity = builder.queueCapacity;
		this.minIntervalPerCommand = builder.minIntervalPerCommand;
	}

	/**
	 * @return the shared defaults: enabled, 50 ms threshold, full sampling
	 */
	public static SlowLogSettings defaults() {
		return DEFAULTS;
	}

	/**
	 * @return a builder pre-filled with the defaults
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * @return whether the slow log is active
	 */
	public boolean isEnabled() {
		return this.enabled;
	}

	/**
	 * @return the client-side latency that marks a command as slow
	 */
	public Duration getThreshold() {
		return this.threshold;
	}

	/**
	 * @return the sampling rate in {@code (0, 1]}
	 */
	public double getSampleRate() {
		return this.sampleRate;
	}

	/**
	 * @return the bounded dispatcher queue capacity
	 */
	public int getQueueCapacity() {
		return this.queueCapacity;
	}

	/**
	 * @return the minimum interval between two logged events of the same command
	 */
	public Duration getMinIntervalPerCommand() {
		return this.minIntervalPerCommand;
	}

	/**
	 * Builder for {@link SlowLogSettings}.
	 */
	public static final class Builder {

		private boolean enabled = true;

		private Duration threshold = DEFAULT_THRESHOLD;

		private double sampleRate = 1.0d;

		private int queueCapacity = DEFAULT_QUEUE_CAPACITY;

		private Duration minIntervalPerCommand = DEFAULT_MIN_INTERVAL;

		private Builder() {
		}

		/**
		 * @param enabled whether the slow log is active
		 * @return this builder
		 */
		public Builder enabled(boolean enabled) {
			this.enabled = enabled;
			return this;
		}

		/**
		 * @param threshold slow command threshold; must be positive (validated by
		 * {@link #build() build})
		 * @return this builder
		 */
		public Builder threshold(Duration threshold) {
			this.threshold = threshold;
			return this;
		}

		/**
		 * @param sampleRate sampling rate in {@code (0, 1]} (validated by {@link #build()
		 * build})
		 * @return this builder
		 */
		public Builder sampleRate(double sampleRate) {
			this.sampleRate = sampleRate;
			return this;
		}

		/**
		 * @param queueCapacity bounded dispatcher queue capacity; must be positive
		 * (validated by {@link #build() build})
		 * @return this builder
		 */
		public Builder queueCapacity(int queueCapacity) {
			this.queueCapacity = queueCapacity;
			return this;
		}

		/**
		 * @param minIntervalPerCommand per-command repeat rate limit; must not be
		 * negative (validated by {@link #build() build})
		 * @return this builder
		 */
		public Builder minIntervalPerCommand(Duration minIntervalPerCommand) {
			this.minIntervalPerCommand = minIntervalPerCommand;
			return this;
		}

		/**
		 * Validate the accumulated values and return the immutable settings.
		 * @return the immutable settings
		 * @throws EasyRedisConfigurationException with a stable error code when any value
		 * is out of range
		 */
		public SlowLogSettings build() {
			if (this.threshold == null || this.threshold.isZero() || this.threshold.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"slow-log.threshold must be a positive duration");
			}
			if (!(this.sampleRate > 0.0d) || this.sampleRate > 1.0d || Double.isNaN(this.sampleRate)) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
						"slow-log.sample-rate must be in (0, 1]");
			}
			if (this.queueCapacity <= 0) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"slow-log.queue-capacity must be positive");
			}
			if (this.minIntervalPerCommand == null || this.minIntervalPerCommand.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"slow-log.min-interval-per-command must not be negative");
			}
			return new SlowLogSettings(this);
		}

	}

}

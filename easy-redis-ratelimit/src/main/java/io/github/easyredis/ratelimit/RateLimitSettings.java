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
package io.github.easyredis.ratelimit;

import java.time.Duration;

/** Manager-level bounds and idle retention for rate-limit state. */
public final class RateLimitSettings {

	private static final RateLimitSettings DEFAULTS = builder().build();

	private final int maxWindowEntries;

	private final Duration maxIdleTime;

	private RateLimitSettings(Builder builder) {
		if (builder.maxWindowEntries <= 0) {
			throw new RateLimitUsageException("maxWindowEntries must be positive");
		}
		if (builder.maxIdleTime == null || builder.maxIdleTime.isZero() || builder.maxIdleTime.isNegative()) {
			throw new RateLimitUsageException("maxIdleTime must be a positive duration");
		}
		this.maxWindowEntries = builder.maxWindowEntries;
		this.maxIdleTime = builder.maxIdleTime;
	}

	/**
	 * @return conservative defaults: 100000 log entries and one hour maximum idle
	 */
	public static RateLimitSettings defaults() {
		return DEFAULTS;
	}

	/**
	 * @return a settings builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * @return maximum number of unit entries retained by one sliding-window key
	 */
	public int getMaxWindowEntries() {
		return this.maxWindowEntries;
	}

	/**
	 * @return maximum idle retention; algorithm recovery/window TTL may be longer
	 */
	public Duration getMaxIdleTime() {
		return this.maxIdleTime;
	}

	/** Builder for {@link RateLimitSettings}. */
	public static final class Builder {

		private int maxWindowEntries = 100_000;

		private Duration maxIdleTime = Duration.ofHours(1);

		private Builder() {
		}

		/**
		 * @param value positive per-key ZSET entry ceiling @return this builder
		 */
		public Builder maxWindowEntries(int value) {
			this.maxWindowEntries = value;
			return this;
		}

		/**
		 * @param value positive maximum idle time @return this builder
		 */
		public Builder maxIdleTime(Duration value) {
			this.maxIdleTime = value;
			return this;
		}

		/**
		 * @return immutable validated settings
		 */
		public RateLimitSettings build() {
			return new RateLimitSettings(this);
		}

	}

}

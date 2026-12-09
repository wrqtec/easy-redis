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
package io.github.easyredis.monitor;

import java.time.Duration;
import java.util.Objects;

/** Bounded scheduling policy for server-side monitoring probes. */
public final class MonitorCollectionSettings {

	private final Duration interval;

	private final Duration timeout;

	private final int maxConcurrent;

	private final boolean critical;

	private MonitorCollectionSettings(Builder builder) {
		this.interval = requirePositive(builder.interval, "interval");
		this.timeout = requirePositive(builder.timeout, "timeout");
		if (builder.maxConcurrent < 1 || builder.maxConcurrent > 32) {
			throw new IllegalArgumentException("maxConcurrent must be between 1 and 32");
		}
		this.maxConcurrent = builder.maxConcurrent;
		this.critical = builder.critical;
	}

	public static Builder builder() {
		return new Builder();
	}

	private static Duration requirePositive(Duration value, String name) {
		Objects.requireNonNull(value, name + " must not be null");
		if (value.isZero() || value.isNegative() || value.toMillis() < 1) {
			throw new IllegalArgumentException(name + " must be at least one millisecond");
		}
		return value;
	}

	public Duration getInterval() {
		return this.interval;
	}

	public Duration getTimeout() {
		return this.timeout;
	}

	public int getMaxConcurrent() {
		return this.maxConcurrent;
	}

	public boolean isCritical() {
		return this.critical;
	}

	public static final class Builder {

		private Duration interval = Duration.ofSeconds(10);

		private Duration timeout = Duration.ofSeconds(2);

		private int maxConcurrent = 2;

		private boolean critical;

		private Builder() {
		}

		public Builder interval(Duration value) {
			this.interval = value;
			return this;
		}

		public Builder timeout(Duration value) {
			this.timeout = value;
			return this;
		}

		public Builder maxConcurrent(int value) {
			this.maxConcurrent = value;
			return this;
		}

		public Builder critical(boolean value) {
			this.critical = value;
			return this;
		}

		public MonitorCollectionSettings build() {
			return new MonitorCollectionSettings(this);
		}

	}

}

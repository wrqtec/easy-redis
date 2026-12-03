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
package io.github.easyredis.cache;

import java.time.Duration;

/** Per-read consistency and stale fallback controls. */
public final class CacheGetOptions {

	private static final CacheGetOptions DEFAULTS = builder().build();

	private final boolean allowStale;

	private final boolean staleIfError;

	private final Duration maxStale;

	private final long minimumVersion;

	private CacheGetOptions(Builder builder) {
		this.allowStale = builder.allowStale;
		this.staleIfError = builder.staleIfError;
		this.maxStale = builder.maxStale;
		this.minimumVersion = builder.minimumVersion;
	}

	public static CacheGetOptions defaults() {
		return DEFAULTS;
	}

	public static Builder builder() {
		return new Builder();
	}

	public boolean isAllowStale() {
		return this.allowStale;
	}

	public boolean isStaleIfError() {
		return this.staleIfError;
	}

	public Duration getMaxStale() {
		return this.maxStale;
	}

	public long getMinimumVersion() {
		return this.minimumVersion;
	}

	public static final class Builder {

		private boolean allowStale;

		private boolean staleIfError;

		private Duration maxStale;

		private long minimumVersion;

		private Builder() {
		}

		public Builder allowStale(boolean value) {
			this.allowStale = value;
			return this;
		}

		public Builder staleIfError(boolean value) {
			this.staleIfError = value;
			return this;
		}

		public Builder maxStale(Duration value) {
			if (value != null && value.isNegative()) {
				throw new CacheUsageException("maxStale must not be negative");
			}
			this.maxStale = value;
			return this;
		}

		public Builder minimumVersion(long value) {
			if (value < 0) {
				throw new CacheUsageException("minimumVersion must not be negative");
			}
			this.minimumVersion = value;
			return this;
		}

		public CacheGetOptions build() {
			return new CacheGetOptions(this);
		}

	}

}

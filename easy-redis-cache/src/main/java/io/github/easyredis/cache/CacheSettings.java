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

/** Immutable local/remote TTL, stale and concurrency settings. */
public final class CacheSettings {

	private final Duration remoteTtl;

	private final Duration ttlJitter;

	private final Duration nullTtl;

	private final Duration localTtl;

	private final Duration localRefreshAfter;

	private final Duration staleWindow;

	private final long maxLocalEntries;

	private final int loaderThreads;

	private CacheSettings(Builder builder) {
		this.remoteTtl = positive("remoteTtl", builder.remoteTtl);
		this.ttlJitter = nonNegative("ttlJitter", builder.ttlJitter);
		if (this.ttlJitter.compareTo(this.remoteTtl) > 0) {
			throw new CacheUsageException("ttlJitter must not exceed remoteTtl");
		}
		this.nullTtl = positive("nullTtl", builder.nullTtl);
		this.localTtl = positive("localTtl", builder.localTtl);
		this.localRefreshAfter = positive("localRefreshAfter", builder.localRefreshAfter);
		if (this.localRefreshAfter.compareTo(this.localTtl) > 0) {
			throw new CacheUsageException("localRefreshAfter must not exceed localTtl");
		}
		this.staleWindow = nonNegative("staleWindow", builder.staleWindow);
		if (builder.maxLocalEntries <= 0 || builder.loaderThreads <= 0) {
			throw new CacheUsageException("maxLocalEntries and loaderThreads must be positive");
		}
		this.maxLocalEntries = builder.maxLocalEntries;
		this.loaderThreads = builder.loaderThreads;
	}

	public static CacheSettings defaults() {
		return builder().build();
	}

	public static Builder builder() {
		return new Builder();
	}

	private static Duration positive(String name, Duration value) {
		if (value == null || value.isZero() || value.isNegative()) {
			throw new CacheUsageException(name + " must be positive");
		}
		try {
			value.toNanos();
		}
		catch (ArithmeticException ex) {
			throw new CacheUsageException(name + " is too large", ex);
		}
		return value;
	}

	private static Duration nonNegative(String name, Duration value) {
		if (value == null || value.isNegative()) {
			throw new CacheUsageException(name + " must not be negative");
		}
		try {
			value.toNanos();
		}
		catch (ArithmeticException ex) {
			throw new CacheUsageException(name + " is too large", ex);
		}
		return value;
	}

	public Duration getRemoteTtl() {
		return this.remoteTtl;
	}

	public Duration getTtlJitter() {
		return this.ttlJitter;
	}

	public Duration getNullTtl() {
		return this.nullTtl;
	}

	public Duration getLocalTtl() {
		return this.localTtl;
	}

	public Duration getLocalRefreshAfter() {
		return this.localRefreshAfter;
	}

	public Duration getStaleWindow() {
		return this.staleWindow;
	}

	public long getMaxLocalEntries() {
		return this.maxLocalEntries;
	}

	public int getLoaderThreads() {
		return this.loaderThreads;
	}

	public static final class Builder {

		private Duration remoteTtl = Duration.ofSeconds(60);

		private Duration ttlJitter = Duration.ofSeconds(5);

		private Duration nullTtl = Duration.ofSeconds(5);

		private Duration localTtl = Duration.ofSeconds(5);

		private Duration localRefreshAfter = Duration.ofSeconds(1);

		private Duration staleWindow = Duration.ofSeconds(30);

		private long maxLocalEntries = 10000;

		private int loaderThreads = 2;

		private Builder() {
		}

		public Builder remoteTtl(Duration value) {
			this.remoteTtl = value;
			return this;
		}

		public Builder ttlJitter(Duration value) {
			this.ttlJitter = value;
			return this;
		}

		public Builder nullTtl(Duration value) {
			this.nullTtl = value;
			return this;
		}

		public Builder localTtl(Duration value) {
			this.localTtl = value;
			return this;
		}

		public Builder localRefreshAfter(Duration value) {
			this.localRefreshAfter = value;
			return this;
		}

		public Builder staleWindow(Duration value) {
			this.staleWindow = value;
			return this;
		}

		public Builder maxLocalEntries(long value) {
			this.maxLocalEntries = value;
			return this;
		}

		public Builder loaderThreads(int value) {
			this.loaderThreads = value;
			return this;
		}

		public CacheSettings build() {
			return new CacheSettings(this);
		}

	}

}

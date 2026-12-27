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

/** Bounded local client-metric collection and trend settings. */
public final class ClientMetricsSettings {

	private final MonitorCollectionSettings collection;

	private final Duration retention;

	private final int maxSeries;

	private final int maxPoints;

	private ClientMetricsSettings(Builder builder) {
		this.collection = builder.collection;
		this.retention = builder.retention;
		this.maxSeries = builder.maxSeries;
		this.maxPoints = builder.maxPoints;
		if (this.retention.isNegative() || this.retention.isZero()
				|| this.retention.compareTo(this.collection.getInterval()) < 0) {
			throw new IllegalArgumentException("client metric retention must be at least one collection interval");
		}
		if (this.maxSeries < 1 || this.maxSeries > 4096) {
			throw new IllegalArgumentException("client metric maxSeries must be between 1 and 4096");
		}
		if (this.maxPoints < this.maxSeries || this.maxPoints > 1000000) {
			throw new IllegalArgumentException("client metric maxPoints must be between maxSeries and 1000000");
		}
	}

	public static Builder builder() {
		return new Builder();
	}

	public MonitorCollectionSettings getCollection() {
		return this.collection;
	}

	public Duration getRetention() {
		return this.retention;
	}

	public int getMaxSeries() {
		return this.maxSeries;
	}

	public int getMaxPoints() {
		return this.maxPoints;
	}

	public static final class Builder {

		private MonitorCollectionSettings collection = MonitorCollectionSettings.builder()
			.interval(Duration.ofSeconds(5))
			.build();

		private Duration retention = Duration.ofMinutes(30);

		private int maxSeries = 512;

		private int maxPoints = 200000;

		private Builder() {
		}

		public Builder collection(MonitorCollectionSettings collection) {
			this.collection = Objects.requireNonNull(collection, "collection must not be null");
			return this;
		}

		public Builder retention(Duration retention) {
			this.retention = Objects.requireNonNull(retention, "retention must not be null");
			return this;
		}

		public Builder maxSeries(int maxSeries) {
			this.maxSeries = maxSeries;
			return this;
		}

		public Builder maxPoints(int maxPoints) {
			this.maxPoints = maxPoints;
			return this;
		}

		public ClientMetricsSettings build() {
			return new ClientMetricsSettings(this);
		}

	}

}

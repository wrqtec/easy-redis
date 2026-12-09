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

import java.util.Objects;
import java.util.Set;

final class DefaultClientMetricsMonitor implements ClientMetricsMonitor {

	private final MonitorCollectionCoordinator<ClientMetricReading> coordinator;

	private final LocalTrendStore trends;

	DefaultClientMetricsMonitor(ClientMetricsSettings settings) {
		Objects.requireNonNull(settings, "settings must not be null");
		this.coordinator = new MonitorCollectionCoordinator<>(settings.getCollection());
		this.trends = new LocalTrendStore(settings.getRetention(), settings.getMaxSeries(), settings.getMaxPoints());
	}

	@Override
	public void register(ClientMetricsSource source) {
		Objects.requireNonNull(source, "source must not be null");
		String instanceName = source.getInstanceName();
		if (instanceName == null || instanceName.trim().isEmpty()) {
			throw new IllegalArgumentException("client metric instanceName must not be blank");
		}
		this.coordinator.register(instanceName, () -> {
			ClientMetricReading reading = source.read();
			this.trends.record(instanceName, reading);
			return reading;
		});
	}

	@Override
	public void start() {
		this.coordinator.start();
	}

	@Override
	public Set<String> instanceNames() {
		return this.coordinator.instanceNames();
	}

	@Override
	public ClientMetricsSnapshot snapshot(String instanceName) {
		Objects.requireNonNull(instanceName, "instanceName must not be null");
		CollectionSnapshot<ClientMetricReading> snapshot = this.coordinator.snapshot(instanceName);
		return snapshot == null ? null : ClientMetricsSnapshot.from(instanceName, snapshot);
	}

	@Override
	public ClientTrendSnapshot trends(String instanceName) {
		Objects.requireNonNull(instanceName, "instanceName must not be null");
		return this.coordinator.snapshot(instanceName) == null ? null : this.trends.snapshot(instanceName);
	}

	@Override
	public void close() {
		this.coordinator.close();
	}

}

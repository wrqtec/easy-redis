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

import io.github.easyredis.core.config.EasyRedisInstanceConfig;

final class DefaultServerMonitorGroup implements ServerMonitorGroup {

	private final MonitorCollectionSettings settings;

	private final MonitorCollectionCoordinator<ServerSnapshot> coordinator;

	DefaultServerMonitorGroup(MonitorCollectionSettings settings) {
		this.settings = Objects.requireNonNull(settings, "settings must not be null");
		this.coordinator = new MonitorCollectionCoordinator<>(settings);
	}

	@Override
	public void register(String instanceName, EasyRedisInstanceConfig monitorConfig) {
		register(instanceName, monitorConfig, MonitorAddressResolver.IDENTITY);
	}

	@Override
	public void register(String instanceName, EasyRedisInstanceConfig monitorConfig,
			MonitorAddressResolver addressResolver) {
		if (instanceName == null || instanceName.trim().isEmpty()) {
			throw new IllegalArgumentException("monitor instanceName must not be blank");
		}
		Objects.requireNonNull(monitorConfig, "monitorConfig must not be null");
		DefaultServerMonitor.validateMonitorCredentials(monitorConfig);
		LettuceServerProbe probe = new LettuceServerProbe(monitorConfig, this.settings, addressResolver);
		try {
			this.coordinator.register(instanceName, probe);
		}
		catch (RuntimeException ex) {
			probe.close();
			throw ex;
		}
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
	public ServerMonitorSnapshot snapshot(String instanceName) {
		Objects.requireNonNull(instanceName, "instanceName must not be null");
		CollectionSnapshot<ServerSnapshot> snapshot = this.coordinator.snapshot(instanceName);
		return snapshot == null ? null : ServerMonitorSnapshot.from(instanceName, snapshot);
	}

	@Override
	public void close() {
		this.coordinator.close();
	}

}

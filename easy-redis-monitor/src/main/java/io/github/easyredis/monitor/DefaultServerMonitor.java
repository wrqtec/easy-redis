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

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;

final class DefaultServerMonitor implements ServerMonitor {

	private final String instanceName;

	private final MonitorCollectionCoordinator<ServerSnapshot> coordinator;

	DefaultServerMonitor(String instanceName, EasyRedisInstanceConfig monitorConfig, MonitorCollectionSettings settings,
			MonitorAddressResolver addressResolver) {
		if (instanceName == null || instanceName.trim().isEmpty()) {
			throw new IllegalArgumentException("monitor instanceName must not be blank");
		}
		validateMonitorCredentials(monitorConfig);
		this.instanceName = instanceName;
		LettuceServerProbe probe = new LettuceServerProbe(monitorConfig, settings, addressResolver);
		this.coordinator = new MonitorCollectionCoordinator<>(settings);
		try {
			this.coordinator.register(instanceName, probe);
			this.coordinator.start();
		}
		catch (RuntimeException ex) {
			this.coordinator.close();
			throw ex;
		}
	}

	static void validateMonitorCredentials(EasyRedisInstanceConfig config) {
		Credentials credentials = config.getCredentials();
		if (!credentials.isPresent() || credentials.getUsername() == null
				|| credentials.getUsername().trim().isEmpty()) {
			throw new IllegalArgumentException(
					"server monitor requires an explicit monitor-only ACL username and password; "
							+ "business or default Redis credentials are never used as a fallback");
		}
		switch (config.getMode()) {
			case SENTINEL:
				Credentials sentinelCredentials = config.getSentinel().getSentinelCredentials();
				if (!sentinelCredentials.isPresent() || sentinelCredentials.getUsername() == null
						|| sentinelCredentials.getUsername().trim().isEmpty()) {
					throw new IllegalArgumentException(
							"sentinel monitor requires explicit sentinel monitor credentials");
				}
				break;
			default:
				break;
		}
	}

	@Override
	public ServerMonitorSnapshot snapshot() {
		return ServerMonitorSnapshot.from(this.instanceName, this.coordinator.snapshot(this.instanceName));
	}

	@Override
	public void close() {
		this.coordinator.close();
	}

}

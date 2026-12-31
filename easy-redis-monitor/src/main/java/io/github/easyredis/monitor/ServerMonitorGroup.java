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

import java.util.Set;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;

/**
 * A group of independently scheduled server monitors sharing one global collection
 * budget.
 */
public interface ServerMonitorGroup extends AutoCloseable {

	/**
	 * Create a group. Nothing connects until {@link #start() start} is called.
	 * @param settings shared collection budget
	 * @return a new group
	 */
	static ServerMonitorGroup create(MonitorCollectionSettings settings) {
		return new DefaultServerMonitorGroup(settings);
	}

	/**
	 * Register an instance with its own monitor-only configuration and connections.
	 * @param instanceName logical instance name
	 * @param monitorConfig monitor-only instance configuration
	 */
	void register(String instanceName, EasyRedisInstanceConfig monitorConfig);

	/**
	 * Register an instance with an address resolver for container or proxied topologies.
	 * @param instanceName logical instance name
	 * @param monitorConfig monitor-only instance configuration
	 * @param addressResolver announced to reachable address resolver
	 */
	void register(String instanceName, EasyRedisInstanceConfig monitorConfig, MonitorAddressResolver addressResolver);

	/**
	 * Start all registered probes. Critical mode waits for each first collection.
	 */
	void start();

	/**
	 * Return registered logical instance names.
	 * @return immutable instance names
	 */
	Set<String> instanceNames();

	/**
	 * Return the latest immutable snapshot, or {@code null} for an unknown instance.
	 * @param instanceName logical instance name
	 * @return current snapshot, never raw command output
	 */
	ServerMonitorSnapshot snapshot(String instanceName);

	/**
	 * Stop all probes and release every independently owned connection and resource.
	 */
	@Override
	void close();

}

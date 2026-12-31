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
package io.github.easyredis.core.health;

/**
 * Layered health status of one Redis instance (design §12). {@link #DEGRADED DEGRADED}
 * exists because a Cluster can serve traffic while not fully healthy (a master missing or
 * slots not fully covered), which must be distinguishable from both fully up and fully
 * down.
 *
 * @author Easy Redis contributors
 */
public enum RedisHealthStatus {

	/**
	 * No probe has completed yet, or the topology could not be read. Startup state of
	 * every instance; a critical instance in this state fails readiness.
	 */
	UNKNOWN,

	/**
	 * The instance serves traffic and every mode-specific invariant holds (for Cluster:
	 * at least one master and full 16384-slot coverage).
	 */
	UP,

	/**
	 * The instance serves traffic but an invariant is violated, e.g. a Cluster with
	 * incomplete slot coverage or without any master in the partition table.
	 */
	DEGRADED,

	/**
	 * The instance does not answer probes within the probe timeout.
	 */
	DOWN

}

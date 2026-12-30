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

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * Critical-aware aggregation of per-instance health into one overall status (design §12,
 * ER-132; consumed by the Boot readiness wiring of ER-143/ER-144). The rules are
 * deliberately stricter than the Spring Boot default:
 *
 * <ul>
 * <li>any <em>critical</em> instance {@link RedisHealthStatus#DOWN DOWN} or
 * {@link RedisHealthStatus#UNKNOWN UNKNOWN} (including a critical instance missing from
 * the health map) makes the whole aggregate {@link RedisHealthStatus#DOWN DOWN};</li>
 * <li>otherwise any critical {@link RedisHealthStatus#DEGRADED DEGRADED} or any
 * non-critical instance not {@link RedisHealthStatus#UP UP} makes the aggregate
 * {@link RedisHealthStatus#DEGRADED DEGRADED};</li>
 * <li>otherwise the aggregate is {@link RedisHealthStatus#UP UP}.</li>
 * </ul>
 * <p>
 * An empty health map aggregates to {@link RedisHealthStatus#UNKNOWN UNKNOWN}.
 *
 * @author Easy Redis contributors
 */
public final class RedisHealthAggregator {

	private RedisHealthAggregator() {
	}

	/**
	 * Aggregate per-instance health into one status.
	 * @param instanceHealth health per instance name, never {@code null}
	 * @param criticalInstances names of instances whose failure breaks readiness, may be
	 * {@code null} or empty
	 * @return the aggregated status
	 */
	public static RedisHealthStatus aggregate(Map<String, RedisHealth> instanceHealth, Set<String> criticalInstances) {
		if (instanceHealth == null) {
			throw new IllegalArgumentException("instanceHealth must not be null");
		}
		if (instanceHealth.isEmpty()) {
			return RedisHealthStatus.UNKNOWN;
		}
		Set<String> critical = (criticalInstances != null) ? criticalInstances : Collections.<String>emptySet();
		for (String name : critical) {
			RedisHealthStatus status = statusOf(instanceHealth.get(name));
			if (status == RedisHealthStatus.DOWN || status == RedisHealthStatus.UNKNOWN) {
				return RedisHealthStatus.DOWN;
			}
		}
		boolean degraded = false;
		for (Map.Entry<String, RedisHealth> entry : instanceHealth.entrySet()) {
			RedisHealthStatus status = statusOf(entry.getValue());
			if (critical.contains(entry.getKey())) {
				degraded |= (status == RedisHealthStatus.DEGRADED);
			}
			else {
				degraded |= (status != RedisHealthStatus.UP);
			}
		}
		return degraded ? RedisHealthStatus.DEGRADED : RedisHealthStatus.UP;
	}

	private static RedisHealthStatus statusOf(RedisHealth health) {
		return (health != null) ? health.getStatus() : RedisHealthStatus.UNKNOWN;
	}

}

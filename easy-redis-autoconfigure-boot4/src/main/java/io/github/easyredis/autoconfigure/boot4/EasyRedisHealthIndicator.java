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
package io.github.easyredis.autoconfigure.boot4;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.health.RedisHealth;
import io.github.easyredis.core.health.RedisHealthAggregator;
import io.github.easyredis.core.health.RedisHealthStatus;
import io.github.easyredis.core.ops.EasyRedisClient;

import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;

/**
 * Critical-aware readiness health indicator named {@code easyRedis} (Boot derives the
 * contributor name from the {@code easyRedisHealthIndicator} bean name). Aggregates the
 * per-instance {@link RedisHealth} of every configured instance through the core
 * {@link RedisHealthAggregator}:
 * <ul>
 * <li>any critical instance {@code DOWN} or {@code UNKNOWN} → {@link Status#DOWN DOWN}
 * (readiness group → 503)</li>
 * <li>a {@code DEGRADED} critical instance, or failures limited to non-critical instances
 * → {@value #DEGRADED_STATUS_CODE} (maps to HTTP 200 through Boot's default status
 * mapping and never fails the readiness group)</li>
 * <li>otherwise → {@link Status#UP UP}</li>
 * </ul>
 * Details keep the native {@link RedisHealthStatus} enum values (never stringified), so
 * programmatic consumers see the core types while JSON rendering prints the enum name.
 * <p>
 * This indicator is a readiness probe only: it is never registered into the liveness
 * group. To wire it into readiness add
 * {@code management.endpoint.health.group.readiness.include=readinessState,easyRedis} to
 * the application configuration — easy-redis never mutates group membership itself.
 * <p>
 * Probing an instance lazily materializes its client bean (assembly does not open
 * connections; the probe itself issues at most one bounded PING). A client that fails to
 * materialize is reported {@code DOWN} with only the sanitized failure type.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisHealthIndicator implements HealthIndicator {

	/**
	 * Status code used when the aggregate is degraded but no critical instance is hard
	 * down: readiness stays available (200) while surfacing the degradation.
	 */
	static final String DEGRADED_STATUS_CODE = "DEGRADED";

	private static final Status DEGRADED = new Status(DEGRADED_STATUS_CODE);

	private final EasyRedisRegistryConfig registryConfig;

	private final Function<String, RedisHealth> probe;

	/**
	 * Create the indicator probing clients through the bean factory.
	 * @param registryConfig the registry configuration
	 * @param beanFactory the bean factory holding the lazy client beans
	 */
	public EasyRedisHealthIndicator(EasyRedisRegistryConfig registryConfig, ListableBeanFactory beanFactory) {
		this(registryConfig, instanceName -> probeInstance(beanFactory, instanceName));
	}

	EasyRedisHealthIndicator(EasyRedisRegistryConfig registryConfig, Function<String, RedisHealth> probe) {
		this.registryConfig = registryConfig;
		this.probe = probe;
	}

	@Override
	public Health health() {
		Map<String, RedisHealth> perInstance = new LinkedHashMap<>();
		Set<String> critical = new LinkedHashSet<>();
		for (String name : this.registryConfig.getInstanceNames()) {
			if (this.registryConfig.getInstance(name).isCritical()) {
				critical.add(name);
			}
			perInstance.put(name, this.probe.apply(name));
		}
		RedisHealthStatus aggregate = RedisHealthAggregator.aggregate(perInstance, critical);
		Health.Builder builder = statusBuilder(aggregate).withDetail("aggregate", aggregate);
		for (Map.Entry<String, RedisHealth> entry : perInstance.entrySet()) {
			builder.withDetail(entry.getKey(), describe(entry.getKey(), entry.getValue()));
		}
		return builder.build();
	}

	private Map<String, Object> describe(String name, RedisHealth health) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("status", health.getStatus());
		details.put("critical", this.registryConfig.getInstance(name).isCritical());
		details.putAll(health.getDetails());
		return details;
	}

	private static Health.Builder statusBuilder(RedisHealthStatus aggregate) {
		switch (aggregate) {
			case UP:
				return Health.up();
			case DEGRADED:
				return Health.status(DEGRADED);
			case DOWN:
				return Health.down();
			default:
				return Health.unknown();
		}
	}

	private static RedisHealth probeInstance(ListableBeanFactory beanFactory, String instanceName) {
		String beanName = EasyRedisClientRegistrar.clientBeanName(instanceName);
		if (!beanFactory.containsBean(beanName)) {
			return RedisHealth.unknown();
		}
		try {
			return beanFactory.getBean(beanName, EasyRedisClient.class).healthChecker().check();
		}
		catch (RuntimeException ex) {
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("failure", ex.getClass().getSimpleName());
			return RedisHealth.down(details);
		}
	}

}

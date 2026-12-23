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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.health.RedisHealth;
import io.github.easyredis.core.health.RedisHealthStatus;
import org.junit.jupiter.api.Test;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link EasyRedisHealthIndicator} (ER-144): the critical x status readiness
 * matrix with a stubbed probe (no Redis needed), the native-type detail contract, and the
 * actuator present/absent classpath forms.
 *
 * @author Easy Redis contributors
 */
class EasyRedisHealthIndicatorTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(
			AutoConfigurations.of(EasyRedisAutoConfiguration.class, EasyRedisJacksonConfiguration.class));

	@Test
	void criticalDownFailsReadiness() {
		Health health = indicator(registry(instance("main", true), instance("cache", false)),
				probes("main", RedisHealth.down(), "cache", RedisHealth.up()))
			.health();
		assertThat(health.getStatus()).isEqualTo(Status.DOWN);
	}

	@Test
	void criticalUnknownFailsReadiness() {
		Health health = indicator(registry(instance("main", true)), probes("main", RedisHealth.unknown())).health();
		assertThat(health.getStatus()).isEqualTo(Status.DOWN);
	}

	@Test
	void degradedCriticalKeepsReadinessAvailable() {
		Health health = indicator(registry(instance("main", true)), probes("main", RedisHealth.degraded())).health();
		assertThat(health.getStatus().getCode()).isEqualTo(EasyRedisHealthIndicator.DEGRADED_STATUS_CODE);
	}

	@Test
	void nonCriticalDownOnlyDegrades() {
		Health health = indicator(registry(instance("main", true), instance("cache", false)),
				probes("main", RedisHealth.up(), "cache", RedisHealth.down()))
			.health();
		assertThat(health.getStatus().getCode()).isEqualTo(EasyRedisHealthIndicator.DEGRADED_STATUS_CODE);
	}

	@Test
	void allUpIsUp() {
		Health health = indicator(registry(instance("main", true), instance("cache", false)),
				probes("main", RedisHealth.up(), "cache", RedisHealth.up()))
			.health();
		assertThat(health.getStatus()).isEqualTo(Status.UP);
	}

	@Test
	void detailsKeepNativeEnumTypes() {
		Health health = indicator(registry(instance("main", true), instance("cache", false)),
				probes("main", RedisHealth.up(), "cache", RedisHealth.down()))
			.health();
		assertThat(health.getDetails().get("aggregate")).isSameAs(RedisHealthStatus.DEGRADED);
		Object main = health.getDetails().get("main");
		assertThat(main).isInstanceOf(Map.class);
		assertThat(((Map<?, ?>) main).get("status")).isSameAs(RedisHealthStatus.UP);
		assertThat(((Map<?, ?>) main).get("critical")).isEqualTo(Boolean.TRUE);
		Object cache = health.getDetails().get("cache");
		assertThat(((Map<?, ?>) cache).get("status")).isSameAs(RedisHealthStatus.DOWN);
		assertThat(((Map<?, ?>) cache).get("critical")).isEqualTo(Boolean.FALSE);
	}

	@Test
	void indicatorIsRegisteredWhenActuatorIsPresent() {
		this.runner.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379").run(context -> {
			assertThat(context).hasBean("easyRedisHealthIndicator");
			assertThat(context).hasSingleBean(EasyRedisHealthIndicator.class);
		});
	}

	@Test
	void indicatorIsAbsentWithoutHealthContributor() {
		this.runner.withClassLoader(new FilteredClassLoader("org.springframework.boot.health"))
			.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379")
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context).doesNotHaveBean("easyRedisHealthIndicator");
				// lifecycle wiring does not depend on actuator
				assertThat(context).hasBean("easyRedisClientLifecycle");
			});
	}

	@Test
	void unreachableRedisReadsAsDownThroughTheRealProbe() {
		this.runner.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399").run(context -> {
			Health health = context.getBean("easyRedisHealthIndicator", EasyRedisHealthIndicator.class).health();
			// the default instance is critical by default, so the failed PING must
			// surface as DOWN (readiness 503), with native detail types
			assertThat(health.getStatus()).isEqualTo(Status.DOWN);
			Object detail = health.getDetails().get("default");
			assertThat(detail).isInstanceOf(Map.class);
			assertThat(((Map<?, ?>) detail).get("status")).isSameAs(RedisHealthStatus.DOWN);
		});
	}

	private static EasyRedisHealthIndicator indicator(EasyRedisRegistryConfig registry,
			Map<String, RedisHealth> probes) {
		return new EasyRedisHealthIndicator(registry, probes::get);
	}

	private static Map<String, RedisHealth> probes(String firstName, RedisHealth first, Object... rest) {
		Map<String, RedisHealth> probes = new LinkedHashMap<>();
		probes.put(firstName, first);
		for (int i = 0; i < rest.length; i += 2) {
			probes.put((String) rest[i], (RedisHealth) rest[i + 1]);
		}
		return probes;
	}

	private static EasyRedisRegistryConfig registry(EasyRedisInstanceConfig... instances) {
		return EasyRedisRegistryConfig.of(java.util.Arrays.asList(instances), null);
	}

	private static EasyRedisInstanceConfig instance(String name, boolean critical) {
		return EasyRedisInstanceConfig.builder(name, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.critical(critical)
			.build();
	}

}

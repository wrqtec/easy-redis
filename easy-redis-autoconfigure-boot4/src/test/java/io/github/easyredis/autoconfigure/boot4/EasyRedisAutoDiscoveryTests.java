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

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistry;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.DefaultEasyRedisRefreshPort;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Public Boot 4 auto-discovery contract tests. The application entry point deliberately
 * relies only on {@link EnableAutoConfiguration}; no easy-redis auto-configuration is
 * enumerated by the tests. Client definitions are inspected without materializing them,
 * so no Redis server is required.
 */
class EasyRedisAutoDiscoveryTests {

	private static final String MODULE_PACKAGE = EasyRedisAutoConfiguration.class.getPackageName() + ".";

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(DiscoveredApplication.class);

	@Test
	void importsContainEveryModuleAutoConfigurationExactlyOnce() {
		List<String> candidates = new ArrayList<>();
		ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).forEach(candidates::add);

		assertThat(candidates).filteredOn((candidate) -> candidate.startsWith(MODULE_PACKAGE))
			.containsExactlyInAnyOrder(EasyRedisAutoConfiguration.class.getName(),
					EasyRedisMonitorAutoConfiguration.class.getName(), EasyRedisJacksonConfiguration.class.getName(),
					EasyRedisObservationAutoConfiguration.class.getName(),
					EasyRedisRefreshAutoConfiguration.class.getName())
			.doesNotHaveDuplicates();
	}

	@Test
	void defaultDiscoveryCreatesRefreshAndObservationBeans() {
		discoveredApplication().withUserConfiguration(RegistryConfiguration.class).run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).hasSingleBean(DefaultEasyRedisRefreshPort.class);
			assertThat(context).hasSingleBean(EasyRedisRefreshTrigger.class);
			assertThat(context).hasSingleBean(MicrometerEasyRedisObservation.class);
			assertThat(context.getBean(EasyRedisObservation.class))
				.isSameAs(context.getBean(MicrometerEasyRedisObservation.class));
		});
	}

	@Test
	void disabledRefreshKeepsDiscoveredCoreAssembly() {
		discoveredApplication().withPropertyValues("easy.redis.refresh.enabled=false").run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(DefaultEasyRedisRefreshPort.class);
			assertThat(context).doesNotHaveBean(EasyRedisRefreshTrigger.class);
			assertThat(context).hasSingleBean(EasyRedisRegistryConfig.class);
		});
	}

	@Test
	void globallyDisabledDiscoverySkipsCoreAndRefreshAssembly() {
		discoveredApplication().withUserConfiguration(RegistryConfiguration.class)
			.withPropertyValues("easy.redis.enabled=false")
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context).doesNotHaveBean(EasyRedisRegistryConfig.class);
				assertThat(context).doesNotHaveBean(EasyRedisClient.class);
				assertThat(context).doesNotHaveBean(DefaultEasyRedisRefreshPort.class);
				assertThat(context).doesNotHaveBean(EasyRedisRefreshTrigger.class);
			});
	}

	@Test
	void userObservationTakesPrecedenceThroughPublicDiscovery() {
		discoveredApplication().withUserConfiguration(RegistryConfiguration.class, CustomObservationConfiguration.class)
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(EasyRedisObservation.class);
				assertThat(context).doesNotHaveBean(MicrometerEasyRedisObservation.class);
			});
	}

	@Test
	void observationUsesBootProvidedRegistryThroughPublicDiscovery() {
		discoveredApplication().run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).hasSingleBean(ObservationRegistry.class);
			assertThat(context).hasSingleBean(MicrometerEasyRedisObservation.class);
			assertThat(context.getBean(EasyRedisObservation.class))
				.isSameAs(context.getBean(MicrometerEasyRedisObservation.class));
		});
	}

	@Test
	void publicDiscoveryRetainsNamedPrimaryAliasLazyAndRegistryBinding() {
		this.runner
			.withPropertyValues("easy.redis.instances.session.mode=standalone",
					"easy.redis.instances.session.nodes=127.0.0.1:6399", "easy.redis.instances.orders.mode=standalone",
					"easy.redis.instances.orders.nodes=127.0.0.1:6398",
					"easy.redis.instances.orders.command-timeout=3s", "easy.redis.primary-instance=orders")
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context.getBeanFactory().getBeanDefinition("ordersRedisClient").isPrimary()).isTrue();
				assertThat(context.getBeanFactory().getBeanDefinition("sessionRedisClient").isPrimary()).isFalse();
				assertThat(context.getBeanFactory().getAliases("ordersRedisClient")).containsExactly("easyRedisClient");
				assertThat(context.getBeanFactory().getBeanDefinition("ordersRedisClient").isLazyInit()).isTrue();
				assertThat(context.getBeanFactory().getBeanDefinition("sessionRedisClient").isLazyInit()).isTrue();
				assertThat(context).hasBean("easyRedisRegistryConfig");
				EasyRedisRegistryConfig registryConfig = context.getBean(EasyRedisRegistryConfig.class);
				assertThat(registryConfig.getInstanceNames()).containsExactlyInAnyOrder("session", "orders");
				assertThat(registryConfig.getPrimaryName()).isEqualTo("orders");
				assertThat(registryConfig.getInstance("orders").getCommandTimeout()).isEqualTo(Duration.ofSeconds(3));
			});
	}

	private ApplicationContextRunner discoveredApplication() {
		return this.runner.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399");
	}

	@Configuration(proxyBeanMethods = false)
	@EnableAutoConfiguration
	static class DiscoveredApplication {

	}

	@Configuration(proxyBeanMethods = false)
	static class RegistryConfiguration {

		@Bean
		ObservationRegistry observationRegistry() {
			return TestObservationRegistry.create();
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class CustomObservationConfiguration {

		@Bean
		EasyRedisObservation customObservation() {
			return EasyRedisObservation.noop();
		}

	}

}

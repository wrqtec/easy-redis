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
package io.github.easyredis.autoconfigure.boot2;

import java.util.List;
import java.util.stream.Collectors;

import brave.Tracer;
import brave.Tracing;
import brave.propagation.StrictCurrentTraceContext;
import brave.test.TestSpanHandler;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.DefaultEasyRedisRefreshPort;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.SpringFactoriesLoader;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Public Boot 2 auto-discovery contract (ER-524). These tests deliberately use
 * {@link EnableAutoConfiguration} rather than explicitly selecting easy-redis
 * auto-configurations. No Redis server is required and client beans remain lazy.
 */
class EasyRedisAutoDiscoveryTests {

	private static final String AUTO_CONFIGURATION_PACKAGE = "io.github.easyredis.autoconfigure.boot2.";

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(DiscoveryApplication.class)
		.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399",
				"easy.redis.client-resources.io-threads=2");

	@Test
	void springFactoriesRegistersEveryAutoConfigurationExactlyOnce() {
		List<String> configurations = SpringFactoriesLoader
			.loadFactoryNames(EnableAutoConfiguration.class, EasyRedisAutoDiscoveryTests.class.getClassLoader())
			.stream()
			.filter((name) -> name.startsWith(AUTO_CONFIGURATION_PACKAGE))
			.collect(Collectors.toList());

		assertThat(configurations).containsExactlyInAnyOrder(EasyRedisAutoConfiguration.class.getName(),
				EasyRedisMonitorAutoConfiguration.class.getName(), EasyRedisJacksonConfiguration.class.getName(),
				EasyRedisObservationAutoConfiguration.class.getName(),
				EasyRedisRefreshAutoConfiguration.class.getName());
		assertThat(configurations).doesNotHaveDuplicates();
	}

	@Test
	void enableAutoConfigurationDiscoversRefreshAndBraveObservation() {
		this.runner.withUserConfiguration(TracerConfiguration.class).run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).hasSingleBean(DefaultEasyRedisRefreshPort.class);
			assertThat(context).hasSingleBean(EasyRedisRefreshTrigger.class);
			assertThat(context).hasBean("easyRedisRefreshPort");
			assertThat(context).hasBean("easyRedisRefreshTrigger");
			assertThat(context).hasSingleBean(BraveEasyRedisObservation.class);
			assertThat(context).hasBean("easyRedisObservation");
			assertThat(context.getBean(EasyRedisObservation.class)).isInstanceOf(BraveEasyRedisObservation.class);
			assertThat(context.getBeanFactory().getBeanDefinition("easyRedisClient").isLazyInit()).isTrue();
		});
	}

	@Test
	void disabledRefreshKeepsDiscoveredCoreAndObservation() {
		this.runner.withUserConfiguration(TracerConfiguration.class)
			.withPropertyValues("easy.redis.refresh.enabled=false")
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context).doesNotHaveBean(DefaultEasyRedisRefreshPort.class);
				assertThat(context).doesNotHaveBean(EasyRedisRefreshTrigger.class);
				assertThat(context).hasSingleBean(EasyRedisRegistryConfig.class);
				assertThat(context).hasSingleBean(BraveEasyRedisObservation.class);
				assertThat(context.getBeanFactory().getBeanDefinition("easyRedisClient").isLazyInit()).isTrue();
			});
	}

	@Test
	void globallyDisabledBacksOffCoreAndDiscoveredRefresh() {
		this.runner.withUserConfiguration(TracerConfiguration.class)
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
	void userObservationBacksOffDiscoveredBraveAdapter() {
		this.runner.withUserConfiguration(TracerConfiguration.class, CustomObservationConfiguration.class)
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(EasyRedisObservation.class);
				assertThat(context).doesNotHaveBean(BraveEasyRedisObservation.class);
				assertThat(context.getBean(EasyRedisObservation.class)).isSameAs(context.getBean("customObservation"));
				assertThat(context).hasSingleBean(DefaultEasyRedisRefreshPort.class);
			});
	}

	@Test
	void missingTracerBacksOffObservationWithoutHidingDiscoveredRefresh() {
		this.runner.run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(EasyRedisObservation.class);
			assertThat(context).doesNotHaveBean(BraveEasyRedisObservation.class);
			assertThat(context).hasSingleBean(DefaultEasyRedisRefreshPort.class);
			assertThat(context).hasSingleBean(EasyRedisRefreshTrigger.class);
		});
	}

	@Configuration(proxyBeanMethods = false)
	@EnableAutoConfiguration
	static class DiscoveryApplication {

	}

	@Configuration(proxyBeanMethods = false)
	static class TracerConfiguration {

		@Bean(destroyMethod = "close")
		StrictCurrentTraceContext braveCurrentTraceContext() {
			return StrictCurrentTraceContext.create();
		}

		@Bean(destroyMethod = "close")
		Tracing braveTracing(StrictCurrentTraceContext currentTraceContext) {
			return Tracing.newBuilder()
				.currentTraceContext(currentTraceContext)
				.addSpanHandler(new TestSpanHandler())
				.build();
		}

		@Bean
		Tracer braveTracer(Tracing tracing) {
			return tracing.tracer();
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

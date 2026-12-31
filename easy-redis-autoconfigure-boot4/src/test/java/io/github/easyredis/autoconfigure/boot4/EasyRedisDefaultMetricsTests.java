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

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.metrics.CommandOutcome;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.metrics.MicrometerEasyRedisMetrics;
import io.github.easyredis.core.ops.EasyRedisClient;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for built-in {@link MicrometerEasyRedisMetrics} assembly (ER-544). Instantiates
 * clients lazily against an unreachable port without connecting to a Redis server.
 */
class EasyRedisDefaultMetricsTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(EasyRedisAutoConfiguration.class, EasyRedisJacksonConfiguration.class))
		.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399",
				"easy.redis.command-timeout=1s", "easy.redis.client-resources.io-threads=2");

	@Test
	void bindsDefaultMicrometerMetricsWhenRegistryPresent() {
		this.runner.withUserConfiguration(RegistryConfiguration.class).run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(EasyRedisClient.class).metrics()).isInstanceOf(MicrometerEasyRedisMetrics.class);
			MeterRegistry registry = context.getBean(SimpleMeterRegistry.class);
			context.getBean(EasyRedisClient.class)
				.metrics()
				.recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(2));
			assertThat(registry.find("easyredis.command.duration").timers())
				.anySatisfy(timer -> assertThat(timer.getId().getTag("instance")).isEqualTo("default"));
		});
	}

	@Test
	void respectsDisabledSettingAndUserOverride() {
		this.runner.withUserConfiguration(RegistryConfiguration.class)
			.withPropertyValues("easy.redis.metrics.enabled=false")
			.run(context -> assertThat(context.getBean(EasyRedisClient.class).metrics())
				.isNotInstanceOf(MicrometerEasyRedisMetrics.class));
		this.runner.withUserConfiguration(RegistryConfiguration.class, CustomMetricsConfiguration.class)
			.run(context -> assertThat(context.getBean(EasyRedisClient.class).metrics())
				.isInstanceOf(CustomMetricsConfiguration.RecordingMetrics.class));
	}

	@Test
	void bindsDistinctInstanceTagsForDefaultAndNamedInstances() {
		this.runner.withUserConfiguration(RegistryConfiguration.class)
			.withPropertyValues("easy.redis.instances.aux.mode=standalone",
					"easy.redis.instances.aux.nodes=127.0.0.1:6399")
			.run(context -> {
				EasyRedisClient main = context.getBean("easyRedisClient", EasyRedisClient.class);
				EasyRedisClient aux = context.getBean("auxRedisClient", EasyRedisClient.class);
				assertThat(main.metrics()).isInstanceOf(MicrometerEasyRedisMetrics.class);
				assertThat(aux.metrics()).isInstanceOf(MicrometerEasyRedisMetrics.class);
				assertThat(main.metrics()).isNotSameAs(aux.metrics());
				main.metrics().recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(1));
				aux.metrics().recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(1));
				MeterRegistry registry = context.getBean(SimpleMeterRegistry.class);
				assertThat(registry.find("easyredis.command.duration").tag("instance", "default").timers()).hasSize(1);
				assertThat(registry.find("easyredis.command.duration").tag("instance", "aux").timers()).hasSize(1);
			});
	}

	@Test
	void helperReturnsNoopWithoutUniqueRegistryOrWhenDisabled() {
		GenericApplicationContext empty = new GenericApplicationContext();
		empty.refresh();
		assertThat(
				EasyRedisMetricsSupport.defaultMetrics(empty.getBeanFactory(), "default", MetricsSettings.defaults()))
			.isNotInstanceOf(MicrometerEasyRedisMetrics.class);
		assertThat(EasyRedisMetricsSupport.defaultMetrics(empty.getBeanFactory(), "default", null))
			.isNotInstanceOf(MicrometerEasyRedisMetrics.class);
		empty.close();
	}

	@Configuration(proxyBeanMethods = false)
	static class RegistryConfiguration {

		@Bean
		SimpleMeterRegistry simpleMeterRegistry() {
			return new SimpleMeterRegistry();
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class CustomMetricsConfiguration {

		@Bean
		RecordingMetrics customMetrics() {
			return new RecordingMetrics();
		}

		static final class RecordingMetrics implements EasyRedisMetrics {

			@Override
			public void recordCommand(String command, CommandOutcome outcome, Duration elapsed) {
			}

			@Override
			public void recordSlowCommand(String command) {
			}

		}

	}

}

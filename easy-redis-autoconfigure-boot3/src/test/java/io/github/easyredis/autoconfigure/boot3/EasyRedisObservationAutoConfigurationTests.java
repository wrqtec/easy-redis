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
package io.github.easyredis.autoconfigure.boot3;

import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistry;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.observability.EasyRedisObservation;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Conditional assembly tests for {@link EasyRedisObservationAutoConfiguration}.
 *
 * @author Easy Redis contributors
 */
class EasyRedisObservationAutoConfigurationTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(EasyRedisObservationAutoConfiguration.class));

	@Test
	void createsMicrometerAdapterWhenRegistryExists() {
		this.runner.withUserConfiguration(RegistryConfiguration.class).run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).hasSingleBean(MicrometerEasyRedisObservation.class);
			assertThat(context.getBean(EasyRedisObservation.class)).isInstanceOf(MicrometerEasyRedisObservation.class);
		});
	}

	@Test
	void backsOffWithoutRegistry() {
		this.runner.run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(EasyRedisObservation.class);
		});
	}

	@Test
	void backsOffWhenObservationApiIsAbsent() {
		this.runner.withClassLoader(new FilteredClassLoader(ObservationRegistry.class)).run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(EasyRedisObservation.class);
		});
	}

	@Test
	void userObservationTakesPrecedence() {
		this.runner.withUserConfiguration(RegistryConfiguration.class, CustomObservationConfiguration.class)
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(EasyRedisObservation.class);
				assertThat(context).doesNotHaveBean(MicrometerEasyRedisObservation.class);
			});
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

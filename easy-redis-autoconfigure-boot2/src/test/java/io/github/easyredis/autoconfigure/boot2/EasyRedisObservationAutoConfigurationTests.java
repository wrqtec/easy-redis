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

import brave.Tracer;
import brave.Tracing;
import brave.propagation.StrictCurrentTraceContext;
import brave.test.TestSpanHandler;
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
	void createsBraveAdapterWhenTracerExists() {
		this.runner.withUserConfiguration(TracerConfiguration.class).run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).hasSingleBean(BraveEasyRedisObservation.class);
			assertThat(context.getBean(EasyRedisObservation.class)).isInstanceOf(BraveEasyRedisObservation.class);
		});
	}

	@Test
	void backsOffWithoutTracer() {
		this.runner.run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(EasyRedisObservation.class);
		});
	}

	@Test
	void backsOffWhenBraveIsAbsent() {
		this.runner.withClassLoader(new FilteredClassLoader(Tracer.class)).run((context) -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(EasyRedisObservation.class);
		});
	}

	@Test
	void userObservationTakesPrecedence() {
		this.runner.withUserConfiguration(TracerConfiguration.class, CustomObservationConfiguration.class)
			.run((context) -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(EasyRedisObservation.class);
				assertThat(context).doesNotHaveBean(BraveEasyRedisObservation.class);
			});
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

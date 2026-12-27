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

import io.github.easyredis.monitor.MonitorAccessSettings;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class EasyRedisMonitorAutoConfigurationTests {

	private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(EasyRedisMonitorAutoConfiguration.class));

	@Test
	void monitorIsDisabledByDefault() {
		this.runner.run((context) -> assertThat(context).doesNotHaveBean(MonitorAccessSettings.class));
	}

	@Test
	void monitorModuleAbsenceBacksOff() {
		this.runner.withClassLoader(new FilteredClassLoader(MonitorAccessSettings.class))
			.withPropertyValues("easy.redis.monitor.enabled=true", "easy.redis.monitor.required-role=MONITOR_READ")
			.run((context) -> assertThat(context).hasNotFailed().doesNotHaveBean(MonitorAccessSettings.class));
	}

	@Test
	void enabledMonitorRequiresAnExplicitRole() {
		this.runner.withPropertyValues("easy.redis.monitor.enabled=true").run((context) -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure())
				.hasRootCauseMessage("easy.redis.monitor.required-role must be configured when monitoring is enabled");
		});
	}

	@Test
	void enabledMonitorRequiresWebMvc() {
		this.runner
			.withPropertyValues("easy.redis.monitor.enabled=true", "easy.redis.monitor.required-role=MONITOR_READ")
			.withClassLoader(new FilteredClassLoader("org.springframework.web.servlet"))
			.run((context) -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure())
					.hasRootCauseMessage("easy.redis.monitor.enabled=true requires spring-webmvc");
			});
	}

	@Test
	void enabledMonitorRequiresSpringSecurity() {
		this.runner
			.withPropertyValues("easy.redis.monitor.enabled=true", "easy.redis.monitor.required-role=MONITOR_READ")
			.withClassLoader(new FilteredClassLoader("org.springframework.security"))
			.run((context) -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure()).hasRootCauseMessage(
						"easy.redis.monitor.enabled=true requires spring-security-config and spring-security-web");
			});
	}

	@Test
	void enabledMonitorExposesItsRequiredRole() {
		this.runner
			.withPropertyValues("easy.redis.monitor.enabled=true", "easy.redis.monitor.required-role= MONITOR_READ ")
			.run((context) -> {
				assertThat(context).hasSingleBean(MonitorAccessSettings.class);
				assertThat(context.getBean(MonitorAccessSettings.class).getRequiredRole()).isEqualTo("MONITOR_READ");
			});
	}

}

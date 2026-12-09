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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.core.hotkey.HotKeyView;
import io.github.easyredis.monitor.ClientMetricReading;
import io.github.easyredis.monitor.ClientMetricSample;
import io.github.easyredis.monitor.ClientMetricsMonitor;
import io.github.easyredis.monitor.ClientMetricsSettings;
import io.github.easyredis.monitor.ClientMetricsSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = EasyRedisMonitorBrowserSmokeTests.SmokeApplication.class,
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "easy.redis.enabled=false", "easy.redis.monitor.enabled=true",
				"easy.redis.monitor.required-role=MONITOR_READ", "easy.redis.monitor.application-name=browser-smoke",
				"easy.redis.monitor.pod-name=local" })
@EnabledIfSystemProperty(named = "easyredis.monitor.browser", matches = "true")
class EasyRedisMonitorBrowserSmokeTests {

	@LocalServerPort
	private int port;

	@Test
	void realBrowserRendersAuthenticatedReadOnlyMonitor() throws Exception {
		Path module = Path.of("").toAbsolutePath();
		Path script = module.getParent().resolve("scripts/smoke-monitor-browser.js");
		Process process = new ProcessBuilder("node", script.toString(), "http://127.0.0.1:" + this.port, "reader",
				"secret")
			.directory(module.toFile())
			.redirectErrorStream(true)
			.start();
		if (!process.waitFor(90, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			throw new AssertionError("browser smoke timed out");
		}
		String output = readOutput(process);
		assertThat(process.exitValue()).as(output).isZero();
		assertThat(output).contains("\"result\":\"PASS\"").contains("\"browserExceptions\":0");
	}

	private static String readOutput(Process process) throws IOException {
		return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
	}

	@SpringBootConfiguration
	@EnableAutoConfiguration
	@Import({ MonitorData.class, TestUsers.class })
	static class SmokeApplication {

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class MonitorData {

		@Bean(destroyMethod = "close")
		ClientMetricsMonitor demoClientMetricsMonitor() {
			ClientMetricsMonitor monitor = ClientMetricsMonitor.create(ClientMetricsSettings.builder().build());
			monitor.register(new ClientMetricsSource() {
				@Override
				public String getInstanceName() {
					return "demo";
				}

				@Override
				public ClientMetricReading read() {
					ClientMetricSample sample = new ClientMetricSample("easyredis.command.duration",
							Collections.singletonMap("command", "GET"), ClientMetricSample.Kind.TIMER, Double.NaN, 100,
							0.5, 0.01);
					return new ClientMetricReading(Instant.now(), Collections.singletonList(sample),
							HotKeyView.disabled().snapshot());
				}
			});
			monitor.start();
			return monitor;
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestUsers {

		@Bean
		InMemoryUserDetailsManager monitorUsers() {
			return new InMemoryUserDetailsManager(
					User.withUsername("reader").password("{noop}secret").roles("MONITOR_READ").build(),
					User.withUsername("other").password("{noop}secret").roles("USER").build());
		}

	}

}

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

import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EasyRedisMonitorWebTests {

	private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(DispatcherServletAutoConfiguration.class,
				WebMvcAutoConfiguration.class, SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class,
				EasyRedisMonitorAutoConfiguration.class))
		.withUserConfiguration(TestUsers.class)
		.withPropertyValues("easy.redis.monitor.enabled=true", "easy.redis.monitor.required-role=MONITOR_READ",
				"easy.redis.monitor.application-name=orders", "easy.redis.monitor.pod-name=orders-0");

	@Test
	void apiAndSpaRequireTheConfiguredRole() {
		this.runner.run((context) -> {
			SecurityFilterChain chain = context.getBean("easyRedisMonitorSecurityFilterChain",
					SecurityFilterChain.class);
			HeaderWriterFilter headerWriter = chain.getFilters()
				.stream()
				.filter(HeaderWriterFilter.class::isInstance)
				.map(HeaderWriterFilter.class::cast)
				.findFirst()
				.orElseThrow(() -> new AssertionError("Monitor chain must contain HeaderWriterFilter"));
			assertThat(ReflectionTestUtils.getField(headerWriter, "shouldWriteHeadersEagerly")).isEqualTo(true);
			MockMvc mvc = mvc(context);
			mvc.perform(get("/easy-redis/monitor/api/overview")).andExpect(status().isUnauthorized());
			mvc.perform(get("/easy-redis/monitor/api/overview/")).andExpect(status().isUnauthorized());
			mvc.perform(get("/easy-redis/monitor")).andExpect(status().isUnauthorized());
			mvc.perform(get("/easy-redis/monitor/")).andExpect(status().isUnauthorized());
			mvc.perform(get("/easy-redis/monitor/api/overview").with(httpBasic("reader", "secret")))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("\"scope\":\"PROCESS_INSTANCE\"")))
				.andExpect(content().string(containsString("\"application\":\"orders\"")))
				.andExpect(content().string(containsString("\"pod\":\"orders-0\"")));
			mvc.perform(get("/easy-redis/monitor/api/overview").with(httpBasic("other", "secret")))
				.andExpect(status().isForbidden());
			mvc.perform(get("/easy-redis/monitor").with(httpBasic("reader", "secret")))
				.andExpect(status().isOk())
				.andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
				.andExpect(content().string(containsString("<title>Easy Redis")));
			mvc.perform(get("/easy-redis/monitor/static/app.js").with(httpBasic("reader", "secret")))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("textContent")));
		});
	}

	@Test
	void unknownInstancesReturn404AndWriteMethodsAreNotExposed() {
		this.runner.run((context) -> {
			MockMvc mvc = mvc(context);
			mvc.perform(get("/easy-redis/monitor/api/servers/missing").with(httpBasic("reader", "secret")))
				.andExpect(status().isNotFound());
			mvc.perform(post("/easy-redis/monitor/api/clients/default").with(httpBasic("reader", "secret")))
				.andExpect(status().is4xxClientError());
		});
	}

	private static MockMvc mvc(org.springframework.web.context.WebApplicationContext context) {
		return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
	}

	@Configuration(proxyBeanMethods = false)
	static class TestUsers {

		@Bean
		InMemoryUserDetailsManager monitorUsers() {
			return new InMemoryUserDetailsManager(
					User.withUsername("reader").password("{noop}secret").roles("MONITOR_READ").build(),
					User.withUsername("other").password("{noop}secret").roles("USER").build());
		}

	}

}

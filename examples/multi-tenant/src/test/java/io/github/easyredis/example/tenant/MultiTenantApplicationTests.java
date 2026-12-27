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
package io.github.easyredis.example.tenant;

import io.github.easyredis.core.ops.EasyRedisClient;
import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Context wiring for both modes. No Redis command is issued by these tests.
 *
 * @author Easy Redis contributors
 */
class MultiTenantApplicationTests {

	@Test
	void defaultModeUsesTheSharedDynamicPrefixClient() {
		try (ConfigurableApplicationContext context = application().run("--example.multitenant.demo.enabled=false")) {
			assertThat(context.getBean(TenantCache.class)).isInstanceOf(DynamicTenantCache.class);
			assertThat(context.getBean("sharedRedisClient", EasyRedisClient.class).getInstanceName())
				.isEqualTo("shared");
		}
	}

	@Test
	void isolatedModeRegistersSeparateTenantClients() {
		try (ConfigurableApplicationContext context = application().profiles("instance-isolated")
			.run("--example.multitenant.demo.enabled=false")) {
			assertThat(context.getBean(TenantCache.class)).isInstanceOf(InstanceTenantCache.class);
			assertThat(context.getBean("alphaRedisClient", EasyRedisClient.class).getInstanceName()).isEqualTo("alpha");
			assertThat(context.getBean("betaRedisClient", EasyRedisClient.class).getInstanceName()).isEqualTo("beta");
		}
	}

	private SpringApplicationBuilder application() {
		return new SpringApplicationBuilder(MultiTenantApplication.class).web(WebApplicationType.NONE)
			.properties("spring.main.banner-mode=off", "example.multitenant.demo.enabled=false");
	}

}

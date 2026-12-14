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
package io.github.easyredis.example.components;

import io.github.easyredis.example.components.ComponentsDemo.ComponentsResult;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs every component against a real standalone Redis in Testcontainers. Docker is
 * mandatory; this test deliberately does not skip or replace Redis with an embedded fake.
 */
class ComponentsExampleIT {

	@Test
	void allFiveComponentsExecuteAgainstStandaloneRedis() {
		try (RedisTestEnvironment environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build())) {
			RedisEndpoint endpoint = environment.getTopology().getSeedEndpoint();
			try (ConfigurableApplicationContext context = new SpringApplicationBuilder(ComponentsApplication.class)
				.web(WebApplicationType.NONE)
				.run("--spring.main.banner-mode=off",
						"--easy.redis.nodes=" + endpoint.getHost() + ":" + endpoint.getPort())) {
				ComponentsResult result = context.getBean(ComponentsDemo.class).getLastResult();
				assertThat(result).isNotNull();
				assertThat(result.rateLimitAllowed()).isTrue();
				assertThat(result.rateLimitRejected()).isTrue();
				assertThat(result.duplicateRejected()).isTrue();
				assertThat(result.replayedResult()).isEqualTo("accepted");
				assertThat(result.bloomHit()).isTrue();
				assertThat(result.cachedValue()).isEqualTo("cached:42");
			}
		}
	}

}

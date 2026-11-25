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
package io.github.easyredis.example.shutdown;

import io.github.easyredis.core.ops.EasyRedisClient;
import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.SmartLifecycle;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Smoke tests for the graceful shutdown example: the skeleton boots with the starter
 * disabled, and the full wiring registers the client and its graceful-shutdown lifecycle
 * bridge without touching Redis (client creation is lazy; the demo runner is disabled for
 * the wiring test).
 *
 * @author Easy Redis contributors
 */
class GracefulShutdownApplicationTests {

	@Test
	void skeletonBootsWithStarterDisabled() {
		try (ConfigurableApplicationContext context = new SpringApplicationBuilder(GracefulShutdownApplication.class)
			.web(WebApplicationType.NONE)
			.properties("spring.main.banner-mode=off", "easy.redis.enabled=false",
					"example.shutdown.demo.enabled=false")
			.run()) {
			assertThat(context.isRunning()).isTrue();
		}
	}

	@Test
	void fullWiringRegistersClientAndLifecycleBridge() {
		try (ConfigurableApplicationContext context = new SpringApplicationBuilder(GracefulShutdownApplication.class)
			.web(WebApplicationType.NONE)
			.properties("spring.main.banner-mode=off", "example.shutdown.demo.enabled=false")
			.run()) {
			assertThat(context.getBean("easyRedisClient")).isInstanceOf(EasyRedisClient.class);
			assertThat(context.getBean("easyRedisClientLifecycle")).isInstanceOf(SmartLifecycle.class);
		}
	}

}

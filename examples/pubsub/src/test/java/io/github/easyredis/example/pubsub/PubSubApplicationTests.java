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
package io.github.easyredis.example.pubsub;

import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Smoke test for the Pub/Sub example: the skeleton boots with the starter disabled and
 * the listener component is registered. A full-wiring smoke is not possible without Redis
 * on purpose: the {@code @RedisListener} subscription is established on a dedicated
 * Pub/Sub connection during lifecycle start, so enabling the starter requires a reachable
 * Redis (covered by {@code PubSubExampleIT}).
 *
 * @author Easy Redis contributors
 */
class PubSubApplicationTests {

	@Test
	void skeletonBootsWithStarterDisabled() {
		try (ConfigurableApplicationContext context = new SpringApplicationBuilder(PubSubApplication.class)
			.web(WebApplicationType.NONE)
			.properties("spring.main.banner-mode=off", "easy.redis.enabled=false",
					"example.pubsub.publisher.enabled=false")
			.run()) {
			assertThat(context.isRunning()).isTrue();
			assertThat(context.getBean(NotificationListener.class)).isNotNull();
		}
	}

}

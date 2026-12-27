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
 * Starts the Pub/Sub example against a real single-node Redis (Testcontainers): the
 * listener infrastructure subscribes on startup and the demo publisher's greeting is
 * delivered to the {@code @RedisListener} method. Requires Docker; fails closed with an
 * actionable message when Docker is unavailable.
 *
 * @author Easy Redis contributors
 */
class PubSubExampleIT {

	@Test
	void listenerReceivesPublishedGreeting() throws InterruptedException {
		try (RedisTestEnvironment environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build())) {
			RedisEndpoint endpoint = environment.getTopology().getSeedEndpoint();
			try (ConfigurableApplicationContext context = new SpringApplicationBuilder(PubSubApplication.class)
				.web(WebApplicationType.NONE)
				.run("--spring.main.banner-mode=off",
						"--easy.redis.nodes=" + endpoint.getHost() + ":" + endpoint.getPort())) {
				NotificationListener listener = context.getBean(NotificationListener.class);
				assertThat(listener.awaitFirst(10_000)).as("greeting delivered to the @RedisListener method").isTrue();
				assertThat(listener.received())
					.anySatisfy((payload) -> assertThat(payload).contains("greetings from the pubsub example"));
			}
		}
	}

}

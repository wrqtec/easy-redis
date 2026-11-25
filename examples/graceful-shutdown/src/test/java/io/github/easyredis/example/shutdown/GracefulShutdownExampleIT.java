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
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.SmartLifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Starts the graceful shutdown example against a real single-node Redis (Testcontainers),
 * lets the heartbeat run, then closes the context and verifies the graceful stop: the
 * lifecycle bridge reports stopped and the closed client rejects further commands.
 * Requires Docker; fails closed with an actionable message when Docker is unavailable.
 *
 * @author Easy Redis contributors
 */
class GracefulShutdownExampleIT {

	@Test
	void contextCloseDrainsAndStopsClientsGracefully() throws InterruptedException {
		try (RedisTestEnvironment environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build())) {
			RedisEndpoint endpoint = environment.getTopology().getSeedEndpoint();
			ConfigurableApplicationContext context = new SpringApplicationBuilder(GracefulShutdownApplication.class)
				.web(WebApplicationType.NONE)
				.properties("spring.main.banner-mode=off",
						"easy.redis.nodes=" + endpoint.getHost() + ":" + endpoint.getPort())
				.run();
			try {
				SmartLifecycle lifecycle = context.getBean("easyRedisClientLifecycle", SmartLifecycle.class);
				HeartbeatDemo demo = context.getBean(HeartbeatDemo.class);
				EasyRedisClient client = context.getBean("easyRedisClient", EasyRedisClient.class);
				assertThat(lifecycle.isRunning()).isTrue();
				assertThat(client.string().get("status", String.class)).isEqualTo("ready");
				assertThat(demo.isHeartbeatAlive()).isTrue();

				context.close();

				assertThat(lifecycle.isRunning()).isFalse();
				assertThatThrownBy(() -> client.string().get("status", String.class))
					.as("closed client rejects further commands")
					.isInstanceOf(RuntimeException.class);
			}
			finally {
				if (context.isActive()) {
					context.close();
				}
			}
		}
	}

}

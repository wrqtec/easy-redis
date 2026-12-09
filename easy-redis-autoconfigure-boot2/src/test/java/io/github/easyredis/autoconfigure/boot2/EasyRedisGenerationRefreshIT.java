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

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import io.github.easyredis.core.generation.GenerationRoutingClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.EasyRedisRefreshResult;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Real Redis refresh, readiness failure and bounded-retirement acceptance for Boot 2. */
class EasyRedisGenerationRefreshIT {

	@Test
	void refreshPublishesNewGenerationAndFailedReadinessRetainsCurrentGeneration() {
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).toxiproxyEnabled(true).build();
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(config)) {
			RedisEndpoint endpoint = environment.getTopology().getSeedEndpoint();
			Set<Long> baselineThreads = redisThreadIds();
			new ApplicationContextRunner()
				.withConfiguration(AutoConfigurations.of(EasyRedisAutoConfiguration.class,
						EasyRedisRefreshAutoConfiguration.class, EasyRedisJacksonConfiguration.class))
				.withPropertyValues("easy.redis.mode=standalone",
						"easy.redis.nodes=" + endpoint.getHost() + ':' + endpoint.getPort(),
						"easy.redis.command-timeout=500ms", "easy.redis.refresh.generation-enabled=true",
						"easy.redis.refresh.generation-max-retention=100ms")
				.run(context -> {
					assertThat(context).hasNotFailed();
					GenerationRoutingClient client = (GenerationRoutingClient) context.getBean(EasyRedisClient.class);
					client.string().set("generation:refresh", "before", java.time.Duration.ofMinutes(1));
					context.getEnvironment()
						.getPropertySources()
						.addFirst(new MapPropertySource("runtime",
								Collections.singletonMap("easy.redis.command-timeout", "2s")));

					EasyRedisRefreshResult refreshed = context.getBean(EasyRedisRefreshTrigger.class).refresh();

					assertThat(refreshed.isSuccess()).isTrue();
					assertThat(client.currentGeneration()).isEqualTo(1);
					awaitRecovered(client);
					assertThat(client.string().get("generation:refresh", String.class)).isEqualTo("before");
					assertThat(client.retiringGenerations()).isZero();
					assertThat(client.activeReferences()).isZero();

					String masterId = environment.getTopology().getMaster().getId();
					environment.faults().disconnect(masterId);
					try {
						context.getEnvironment()
							.getPropertySources()
							.addFirst(new MapPropertySource("failed-runtime",
									Collections.singletonMap("easy.redis.command-timeout", "3s")));
						EasyRedisRefreshResult failed = context.getBean(EasyRedisRefreshTrigger.class).refresh();
						assertThat(failed.isSuccess()).isFalse();
						assertThat(client.currentGeneration()).isEqualTo(1);
					}
					finally {
						environment.faults().reconnect(masterId);
					}
					awaitRecovered(client);
					assertThat(client.string().get("generation:refresh", String.class)).isEqualTo("before");
					assertThat(client.retiringGenerations()).isZero();
					assertThat(client.activeReferences()).isZero();
				});
			awaitNoNewRedisThreads(baselineThreads);
		}
	}

	private static void awaitNoNewRedisThreads(Set<Long> baseline) {
		long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
		Set<Long> remaining = redisThreadIds();
		remaining.removeAll(baseline);
		while (!remaining.isEmpty() && System.nanoTime() < deadline) {
			java.util.concurrent.locks.LockSupport.parkNanos(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(50));
			remaining = redisThreadIds();
			remaining.removeAll(baseline);
		}
		assertThat(remaining).isEmpty();
	}

	private static Set<Long> redisThreadIds() {
		Set<Long> result = new HashSet<>();
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			if (thread.isAlive() && (thread.getName().startsWith("lettuce-")
					|| thread.getName().startsWith("easy-redis-") || thread.getName().startsWith("easyredis-"))) {
				result.add(thread.getId());
			}
		}
		return result;
	}

	private static void awaitRecovered(EasyRedisClient client) {
		long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
		while (true) {
			try {
				client.string().get("generation:probe", String.class);
				return;
			}
			catch (RuntimeException ex) {
				if (System.nanoTime() > deadline) {
					throw new AssertionError("client did not recover within 30s of proxy reconnect", ex);
				}
				java.util.concurrent.locks.LockSupport
					.parkNanos(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(200));
			}
		}
	}

}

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
package io.github.easyredis.example.multi;

import io.github.easyredis.core.ops.EasyRedisClient;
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
 * Starts the named multi-instance example against a real single-node Redis
 * (Testcontainers): both named instances point at the same server and stay isolated
 * through their configured key prefixes. Requires Docker; fails closed with an actionable
 * message when Docker is unavailable.
 *
 * @author Easy Redis contributors
 */
class NamedMultiInstanceExampleIT {

	@Test
	void namedInstancesWriteUnderTheirOwnKeyPrefixes() {
		try (RedisTestEnvironment environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build())) {
			RedisEndpoint endpoint = environment.getTopology().getSeedEndpoint();
			String nodes = endpoint.getHost() + ":" + endpoint.getPort();
			try (ConfigurableApplicationContext context = new SpringApplicationBuilder(
					NamedMultiInstanceApplication.class)
				.web(WebApplicationType.NONE)
				.properties("spring.main.banner-mode=off", "easy.redis.instances.cache.nodes=" + nodes,
						"easy.redis.instances.analytics.nodes=" + nodes)
				.run()) {
				EasyRedisClient cache = context.getBean("cacheRedisClient", EasyRedisClient.class);
				EasyRedisClient analytics = context.getBean("analyticsRedisClient", EasyRedisClient.class);
				assertThat(cache.string().get("hot", String.class)).isEqualTo("from-cache");
				assertThat(analytics.string().get("events", String.class)).isEqualTo("from-analytics");
				// Prefix isolation: the analytics client cannot see the cache key.
				assertThat(analytics.string().get("hot", String.class)).isNull();
				assertThat(context.getBean("easyRedisClient", EasyRedisClient.class)).isSameAs(cache);
			}
		}
	}

}

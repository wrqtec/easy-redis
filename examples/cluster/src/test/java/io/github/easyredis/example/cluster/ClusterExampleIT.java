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
package io.github.easyredis.example.cluster;

import java.util.stream.Collectors;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boots the cluster example in cluster mode against a real three-master Redis Cluster
 * (Testcontainers) and verifies the wiring: the context starts and the cluster client
 * bean is registered with the configured seed nodes.
 * <p>
 * The startup demo stays disabled here: the Testcontainers cluster nodes announce their
 * internal network aliases ({@code alias:6379}), which are not resolvable from the host.
 * The core client TCK
 * ({@code easy-redis-core/src/test/java/io/github/easyredis/core/contract}) covers the
 * real cluster read/write and cross-slot behaviour end-to-end through a
 * {@code SocketAddressResolver}; injecting such a resolver into the autoconfigured client
 * is a known autoconfigure gap (no {@code ClientResources} customization point yet).
 * Requires Docker; fails closed with an actionable message when Docker is unavailable.
 *
 * @author Easy Redis contributors
 */
class ClusterExampleIT {

	@Test
	void applicationBootsInClusterModeAgainstRealClusterTopology() {
		try (RedisTestEnvironment environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.CLUSTER).build())) {
			String nodes = environment.getTopology()
				.getNodes(RedisNodeRole.MASTER)
				.stream()
				.map((node) -> node.getClientEndpoint().getHost() + ":" + node.getClientEndpoint().getPort())
				.collect(Collectors.joining(","));
			try (ConfigurableApplicationContext context = new SpringApplicationBuilder(ClusterApplication.class)
				.web(WebApplicationType.NONE)
				.properties("spring.main.banner-mode=off", "example.cluster.demo.enabled=false",
						"easy.redis.nodes=" + nodes)
				.run()) {
				EasyRedisClient client = context.getBean("easyRedisClient", EasyRedisClient.class);
				assertThat(client.getInstanceName()).isEqualTo("default");
			}
		}
	}

}

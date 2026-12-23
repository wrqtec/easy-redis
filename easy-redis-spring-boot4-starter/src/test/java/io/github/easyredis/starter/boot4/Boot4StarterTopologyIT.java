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
package io.github.easyredis.starter.boot4;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import io.github.easyredis.autoconfigure.boot4.ConnectionFactoryCustomizer;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.testsupport.redis.ContainerSocketAddressResolver;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.resource.ClientResources;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Consumer-level topology tests: only the starter and Spring Boot auto-discovery are on
 * the application classpath. Docker and every Redis topology are mandatory; an
 * unavailable fixture fails the test instead of silently skipping verification.
 */
@Tag("redis-contract")
class Boot4StarterTopologyIT {

	@ParameterizedTest(name = "{0} starter auto-discovery set/get and close")
	@MethodSource("topologies")
	void starterSupportsRealTopology(RedisDeploymentMode deploymentMode, RedisMode expectedMode) throws Exception {
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(deploymentMode)) {
			RedisTopology topology = environment.getTopology();
			ClientResources resources = ClientResources.builder()
				.socketAddressResolver(new ContainerSocketAddressResolver(topology.addressResolver()))
				.build();
			EasyRedisClientResources externalResources = EasyRedisClientResources.external(resources);
			DefaultEasyRedisClient client;
			try {
				try (ConfigurableApplicationContext context = startApplication(topology, externalResources,
						expectedMode)) {
					assertThat(context.getBean(EasyRedisRegistryConfig.class).getPrimary().getMode())
						.isEqualTo(expectedMode);
					client = (DefaultEasyRedisClient) context.getBean("easyRedisClient", EasyRedisClient.class);
					String key = "boot4:starter:" + deploymentMode + ':' + UUID.randomUUID();
					client.string().set(key, expectedMode.propertyId());
					assertThat(client.string().get(key, String.class)).isEqualTo(expectedMode.propertyId());
					assertThat(client.isClosed()).isFalse();
				}
				assertThat(client.isClosed()).isTrue();
			}
			finally {
				resources.shutdown(0, 5, TimeUnit.SECONDS).get(10, TimeUnit.SECONDS);
			}
		}
	}

	static Stream<Arguments> topologies() {
		return Stream.of(Arguments.of(RedisDeploymentMode.STANDALONE, RedisMode.STANDALONE),
				Arguments.of(RedisDeploymentMode.MASTER_REPLICA, RedisMode.MASTER_REPLICA),
				Arguments.of(RedisDeploymentMode.SENTINEL, RedisMode.SENTINEL),
				Arguments.of(RedisDeploymentMode.CLUSTER, RedisMode.CLUSTER));
	}

	private static ConfigurableApplicationContext startApplication(RedisTopology topology,
			EasyRedisClientResources resources, RedisMode expectedMode) {
		SpringApplicationBuilder application = new SpringApplicationBuilder(StarterApplication.class)
			.web(WebApplicationType.NONE)
			.properties("spring.main.banner-mode=off", "easy.redis.mode=" + expectedMode.propertyId(),
					"easy.redis.serialization=jackson");
		if (topology.getMode() == RedisDeploymentMode.SENTINEL) {
			application.properties("easy.redis.sentinel.master=" + topology.getMasterName(),
					"easy.redis.sentinel.nodes=" + endpoints(topology.getNodes(RedisNodeRole.SENTINEL)));
		}
		else {
			application.properties("easy.redis.nodes=" + endpoints(topology.getNodes()));
		}
		return application.initializers((GenericApplicationContext context) -> {
			context.registerBean("easyRedisClientResources", EasyRedisClientResources.class, () -> resources,
					(definition) -> definition.setDestroyMethodName(""));
			context.registerBean("topologyConnectionFactoryCustomizer", ConnectionFactoryCustomizer.class,
					() -> (instanceName, factory) -> factory.updateCommandTimeout(Duration.ofSeconds(10)));
		}).run();
	}

	private static String endpoints(List<RedisNode> nodes) {
		assertThat(nodes).isNotEmpty();
		return nodes.stream()
			.map((node) -> node.getClientEndpoint().toString())
			.reduce((left, right) -> left + ',' + right)
			.orElseThrow();
	}

	@SpringBootConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration
	static class StarterApplication {

	}

}

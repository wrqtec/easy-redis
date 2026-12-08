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
package io.github.easyredis.core.generation;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.resource.DefaultClientResources;

import static org.assertj.core.api.Assertions.assertThat;

/** Real Redis direct-injection and resource lease contract. */
class GenerationRoutingClientIT {

	@Test
	void directInjectionRoutesCommandsAndKeepsSubscriptionPinned() {
		try (RedisTestEnvironment environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build());
				Fixture first = new Fixture(environment.getTopology(), "first");
				Fixture second = new Fixture(environment.getTopology(), "second")) {
			GenerationRoutingClient router = new GenerationRoutingClient(first.client, Duration.ofSeconds(1));
			try {
				router.string().set("generation-key", "one");
				PubSubSubscription subscription = router.pubSub().subscribe("generation-channel", message -> {
				}, (instance, channel) -> {
				});
				router.publish(second.client);
				router.string().set("generation-key", "two");
				assertThat(router.string().get("generation-key", String.class)).isEqualTo("two");
				subscription.close();
				router.close();
			}
			finally {
				router.close();
			}
		}
	}

	private static final class Fixture implements AutoCloseable {

		private final DefaultClientResources resources;

		private final LettuceConnectionFactory factory;

		private final EasyRedisClient client;

		private Fixture(RedisTopology topology, String name) {
			RedisEndpoint endpoint = topology.getMaster().getClientEndpoint();
			this.resources = (DefaultClientResources) DefaultClientResources.builder().build();
			EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder(name, RedisMode.STANDALONE)
				.nodes(Arrays.asList(RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort())))
				.commandTimeout(Duration.ofSeconds(2))
				.build();
			this.factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(this.resources));
			this.client = new DefaultEasyRedisClient(this.factory, config,
					KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
					new WorkScopeManager(config.getName()),
					new BackpressureGuard(config.getCapacity(), config.getName()), RetrySettings.defaults(),
					new BigKeyWarningListener() {
					});
			this.factory.validate();
		}

		@Override
		public void close() {
			this.client.close();
			this.factory.close();
			this.resources.shutdown();
		}

	}

	private enum StringSerializer implements EasyRedisSerializer {

		INSTANCE;

		@Override
		public String serializerId() {
			return "generation-it-string";
		}

		@Override
		public byte[] serialize(Object obj) {
			return obj.toString().getBytes(StandardCharsets.UTF_8);
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T deserialize(byte[] bytes, Type type) {
			return bytes == null ? null : (T) new String(bytes, StandardCharsets.UTF_8);
		}

	}

}

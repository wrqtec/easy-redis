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

package io.github.easyredis.buildtests.stress;

import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.metrics.MicrometerEasyRedisMetrics;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisAddressResolver;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;

/** Real independently owned client resources for stress and soak workers. */
final class RealStressClient implements AutoCloseable {

	static final String SHARED_PREFIX = "stress:";

	private final DefaultEasyRedisClient client;

	private final LettuceConnectionFactory factory;

	private final ClientResources resources;

	private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

	RealStressClient(String name, String host, int port) {
		this(name, host, port, SHARED_PREFIX);
	}

	RealStressClient(String name, String host, int port, String prefix) {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder(name, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of(host, port)))
			.commandTimeout(Duration.ofSeconds(2))
			.keyPrefix(prefix)
			.build();
		this.resources = DefaultClientResources.create();
		this.factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(this.resources));
		this.client = new DefaultEasyRedisClient(this.factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), Utf8StressSerializer.INSTANCE,
				new WorkScopeManager(name), new BackpressureGuard(config.getCapacity(), name), RetrySettings.defaults(),
				new BigKeyWarningListener() {
				}, new MicrometerEasyRedisMetrics(this.meterRegistry, name, config.getMetrics()), null);
		this.factory.validate();
	}

	private RealStressClient(String name, EasyRedisInstanceConfig config, ClientResources resources) {
		this.resources = resources;
		this.factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(resources));
		this.client = new DefaultEasyRedisClient(this.factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), Utf8StressSerializer.INSTANCE,
				new WorkScopeManager(name), new BackpressureGuard(config.getCapacity(), name), RetrySettings.defaults(),
				new BigKeyWarningListener() {
				}, new MicrometerEasyRedisMetrics(this.meterRegistry, name, config.getMetrics()), null);
		this.factory.validate();
	}

	static RealStressClient topology(RedisTopology topology, String prefix) {
		return topology(topology, prefix, true);
	}

	static RealStressClient topology(RedisTopology topology, String prefix, boolean metricsEnabled) {
		String name = "perf-" + topology.getMode().name().toLowerCase();
		RedisMode mode = RedisMode.valueOf(topology.getMode().name());
		EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder(name, mode)
			.commandTimeout(Duration.ofSeconds(5))
			.keyPrefix(prefix)
			.metrics(MetricsSettings.builder().enabled(metricsEnabled).build());
		if (mode == RedisMode.SENTINEL) {
			builder.sentinel(SentinelSettings.of(topology.getMasterName(),
					addresses(topology.getNodes(RedisNodeRole.SENTINEL)), Credentials.NONE));
		}
		else {
			builder.nodes(addresses(topology.getNodes(RedisNodeRole.MASTER)));
		}
		ClientResources resources = DefaultClientResources.builder()
			.socketAddressResolver(new TopologySocketAddressResolver(topology.addressResolver()))
			.build();
		return new RealStressClient(name, builder.build(), resources);
	}

	private static List<RedisNodeAddress> addresses(List<RedisNode> nodes) {
		List<RedisNodeAddress> addresses = new ArrayList<>();
		for (RedisNode node : nodes) {
			RedisEndpoint endpoint = node.getClientEndpoint();
			addresses.add(RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort()));
		}
		return addresses;
	}

	EasyRedisClient client() {
		return this.client;
	}

	EasyRedisSerializer serializer() {
		return Utf8StressSerializer.INSTANCE;
	}

	MeterRegistry meterRegistry() {
		return this.meterRegistry;
	}

	@Override
	public void close() {
		this.client.close();
		this.factory.close();
		this.resources.shutdown(0, 5, TimeUnit.SECONDS);
		this.meterRegistry.close();
	}

	private static final class TopologySocketAddressResolver extends SocketAddressResolver {

		private final RedisAddressResolver resolver;

		private TopologySocketAddressResolver(RedisAddressResolver resolver) {
			this.resolver = resolver;
		}

		@Override
		public SocketAddress resolve(RedisURI redisURI) {
			try {
				RedisEndpoint endpoint = this.resolver.resolve(redisURI.getHost(), redisURI.getPort());
				return new InetSocketAddress(endpoint.getHost(), endpoint.getPort());
			}
			catch (IllegalArgumentException ex) {
				return super.resolve(redisURI);
			}
		}

	}

	private enum Utf8StressSerializer implements EasyRedisSerializer {

		INSTANCE;

		@Override
		public String serializerId() {
			return "utf8-stress";
		}

		@Override
		public byte[] serialize(Object obj) {
			return obj.toString().getBytes(StandardCharsets.UTF_8);
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T deserialize(byte[] bytes, Type type) {
			if (type != String.class) {
				throw new IllegalArgumentException("Stress values must be read as strings");
			}
			return (T) new String(bytes, StandardCharsets.UTF_8);
		}

	}

}

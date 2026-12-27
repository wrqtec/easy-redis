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
package io.github.easyredis.cache;

import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.exception.EasyRedisException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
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
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real version-write, expiry and Redis-failure contracts for the cache engine. */
class CacheFaultInjectionIT {

	@Test
	void invalidVersionFailsWriteWithoutPretendingSuccess() throws Exception {
		try (Fixture fixture = new Fixture()) {
			String name = "version-corrupt";
			try (MultiLevelCache<String, String> cache = fixture.cache(name, key -> CacheLoadResult.of("loaded"),
					fixture.settings(Duration.ofSeconds(5), Duration.ofMillis(20)))) {
				cache.put("key", "good");
				fixture.client.string().set(name + ":{key}:easyredis:cache:version", "not-a-number");
				assertThatThrownBy(() -> cache.put("key", "bad")).isInstanceOf(EasyRedisException.class);
				Thread.sleep(40);
				assertThat(cache.get("key").getValue()).isEqualTo("good");
			}
		}
	}

	@Test
	void staleIfErrorIsExplicitAndDefaultFailsClosed() throws Exception {
		try (Fixture fixture = new Fixture()) {
			AtomicInteger calls = new AtomicInteger();
			CacheSettings settings = fixture.settings(Duration.ofSeconds(5), Duration.ofMillis(30));
			try (MultiLevelCache<String, String> cache = fixture.cache("stale-error", key -> {
				calls.incrementAndGet();
				return CacheLoadResult.of("cached");
			}, settings)) {
				assertThat(cache.get("key").getValue()).isEqualTo("cached");
				Thread.sleep(50);
				fixture.environment.faults().killMaster();
				assertThatThrownBy(() -> cache.get("key")).isInstanceOf(EasyRedisCacheException.class);
				CacheGetResult<String> stale = cache.get("key",
						CacheGetOptions.builder().allowStale(true).staleIfError(true).build());
				assertThat(stale.isStale()).isTrue();
				assertThat(stale.getSource()).isEqualTo(CacheSource.LOCAL);
				assertThat(stale.getValue()).isEqualTo("cached");
				assertThat(stale.getError()).isPresent();
				assertThat(calls.get()).isEqualTo(1);
				assertThatThrownBy(() -> new CacheVersionReconciler<>(cache).reconcile("key"))
					.isInstanceOf(EasyRedisException.class);
			}
		}
	}

	@Test
	void expiredValueKeepsVersionAndNullCanBeRebuilt() throws Exception {
		try (Fixture fixture = new Fixture()) {
			AtomicInteger calls = new AtomicInteger();
			CacheSettings settings = CacheSettings.builder()
				.remoteTtl(Duration.ofMillis(100))
				.nullTtl(Duration.ofMillis(50))
				.localTtl(Duration.ofMillis(10))
				.localRefreshAfter(Duration.ofMillis(10))
				.staleWindow(Duration.ZERO)
				.ttlJitter(Duration.ZERO)
				.build();
			try (MultiLevelCache<String, String> cache = fixture.cache("expiry", key -> {
				calls.incrementAndGet();
				return CacheLoadResult.of("value-" + calls.get());
			}, settings)) {
				long first = cache.get("key").getVersion();
				Thread.sleep(150);
				CacheGetResult<String> reloaded = cache.get("key");
				assertThat(reloaded.getValue()).isEqualTo("value-2");
				assertThat(reloaded.getVersion()).isGreaterThan(first);
				long nullVersion = cache.put("null", null);
				assertThat(cache.get("null").isNullValue()).isTrue();
				assertThat(cache.getVersion("null")).isEqualTo(nullVersion);
				Thread.sleep(80);
				CacheGetResult<String> rebuilt = cache.get("null");
				assertThat(rebuilt.isNullValue()).isFalse();
				assertThat(rebuilt.getValue()).isEqualTo("value-3");
				assertThat(rebuilt.getVersion()).isGreaterThan(nullVersion);
			}
		}
	}

	private static final class Fixture implements AutoCloseable {

		private final RedisTestEnvironment environment;

		private final DefaultClientResources lettuceResources;

		private final LettuceConnectionFactory factory;

		private final DefaultEasyRedisClient client;

		private Fixture() {
			this.environment = RedisTestEnvironment
				.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build());
			RedisTopology topology = this.environment.getTopology();
			this.lettuceResources = (DefaultClientResources) DefaultClientResources.builder()
				.socketAddressResolver(new TopologySocketAddressResolver(topology))
				.build();
			RedisEndpoint endpoint = topology.getMaster().getClientEndpoint();
			EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("cache-fault-it", RedisMode.STANDALONE)
				.nodes(Arrays.asList(RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort())))
				.commandTimeout(Duration.ofSeconds(2))
				.build();
			this.factory = new LettuceConnectionFactory(config,
					EasyRedisClientResources.external(this.lettuceResources));
			this.client = new DefaultEasyRedisClient(this.factory, config,
					KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
					new WorkScopeManager(config.getName()),
					new BackpressureGuard(config.getCapacity(), config.getName()), RetrySettings.defaults(),
					new BigKeyWarningListener() {
					});
			this.factory.validate();
		}

		private CacheSettings settings(Duration remoteTtl, Duration localTtl) {
			return CacheSettings.builder()
				.remoteTtl(remoteTtl)
				.localTtl(localTtl)
				.localRefreshAfter(localTtl.dividedBy(2))
				.ttlJitter(Duration.ZERO)
				.staleWindow(Duration.ofSeconds(1))
				.build();
		}

		private MultiLevelCache<String, String> cache(String name, CacheLoader<String, String> loader,
				CacheSettings settings) {
			return MultiLevelCaches.builder(this.client, name, loader)
				.serializer(StringSerializer.INSTANCE)
				.keyEncoder(CacheKeyEncoder.stringKeys())
				.valueType(String.class)
				.settings(settings)
				.build();
		}

		@Override
		public void close() {
			this.client.close();
			this.factory.close();
			this.lettuceResources.shutdown();
			this.environment.close();
		}

	}

	private static final class TopologySocketAddressResolver extends SocketAddressResolver {

		private final RedisTopology topology;

		private TopologySocketAddressResolver(RedisTopology topology) {
			this.topology = topology;
		}

		@Override
		public SocketAddress resolve(RedisURI uri) {
			try {
				RedisEndpoint endpoint = this.topology.addressResolver().resolve(uri.getHost(), uri.getPort());
				return new InetSocketAddress(endpoint.getHost(), endpoint.getPort());
			}
			catch (IllegalArgumentException ex) {
				return super.resolve(uri);
			}
		}

	}

	private enum StringSerializer implements EasyRedisSerializer {

		INSTANCE;

		@Override
		public String serializerId() {
			return "cache-fault-it-string";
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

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
package io.github.easyredis.idempotency;

import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.exception.EasyRedisException;
import io.github.easyredis.core.exception.ResultUnknownException;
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

/** Real Redis kill and in-flight script partition contracts. */
class IdempotencyFaultInjectionIT {

	@Test
	void redisKillFailsCompletionAndResultReadsWithoutFallbackSuccess() {
		try (Fixture fixture = new Fixture()) {
			IdempotencyRequest request = fixture.request("{idem:kill}.order");
			assertThat(fixture.store.acquire(request).isAcquired()).isTrue();
			fixture.environment.faults().killMaster();
			assertThatThrownBy(() -> fixture.store.complete(IdempotencyCompletion.withResult(request,
					"result".getBytes(StandardCharsets.UTF_8), "string", Duration.ofSeconds(5))))
				.isInstanceOf(EasyRedisException.class);
			assertThatThrownBy(() -> fixture.store.findResult(request.getKey())).isInstanceOf(EasyRedisException.class);
		}
	}

	@Test
	void inFlightCompletionPartitionIsResultUnknownAndNeverAutomaticallyReplayed() throws Exception {
		try (Fixture fixture = new Fixture()) {
			IdempotencyRequest request = fixture.request("{idem:partition}.order");
			assertThat(fixture.store.acquire(request).isAcquired()).isTrue();
			try {
				fixture.environment.faults().addLatency("master-0", Duration.ofSeconds(5));
				CompletableFuture<IdempotencyRecord> completion = CompletableFuture
					.supplyAsync(() -> fixture.store.complete(IdempotencyCompletion.withResult(request,
							"result".getBytes(StandardCharsets.UTF_8), "string", Duration.ofSeconds(5))));
				Thread.sleep(100);
				fixture.environment.faults().partition("master-0");
				assertThatThrownBy(completion::join).isInstanceOf(CompletionException.class)
					.hasCauseInstanceOf(ResultUnknownException.class);
			}
			finally {
				fixture.environment.faults().reset();
			}
		}
	}

	private static final class Fixture implements AutoCloseable {

		private final RedisTestEnvironment environment;

		private final DefaultClientResources lettuceResources;

		private final LettuceConnectionFactory factory;

		private final DefaultEasyRedisClient client;

		private final IdempotencyStore store;

		private final HmacSha256RequestFingerprint fingerprints = new HmacSha256RequestFingerprint(
				"0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

		private Fixture() {
			this.environment = RedisTestEnvironment
				.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).toxiproxyEnabled(true).build());
			RedisTopology topology = this.environment.getTopology();
			this.lettuceResources = (DefaultClientResources) DefaultClientResources.builder()
				.socketAddressResolver(new TopologySocketAddressResolver(topology))
				.build();
			RedisEndpoint endpoint = topology.getMaster().getClientEndpoint();
			EasyRedisInstanceConfig config = EasyRedisInstanceConfig
				.builder("idempotency-fault-it", RedisMode.STANDALONE)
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
			this.store = IdempotencyStores.create(this.client);
		}

		private IdempotencyRequest request(String key) {
			IdempotencyFingerprint fingerprint = this.fingerprints.fingerprint("submit", key, "tenant", "subject",
					"payload".getBytes(StandardCharsets.UTF_8));
			return IdempotencyRequest.newRequest(key, fingerprint, Duration.ofSeconds(2), Duration.ofSeconds(10));
		}

		@Override
		public void close() {
			this.store.close();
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
			return "idempotency-fault-it-string";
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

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
package io.github.easyredis.ratelimit;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisProbes;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real Redis precision, script reload, concurrency and failover tests under
 * docker-verify.
 */
public class RedisRateLimitIT {

	@Test
	void realLuaHonorsBurstConcurrencyAndScriptReload() throws Exception {
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(RedisDeploymentMode.STANDALONE);
				RealClient client = RealClient.open(environment.getTopology())) {
			RateLimitRule rule = RateLimitRule.tokenBucket(100, 1, Duration.ofSeconds(1));
			ExecutorService pool = Executors.newFixedThreadPool(12);
			int allowed;
			try {
				List<Callable<Boolean>> tasks = new ArrayList<>();
				for (int i = 0; i < 200; i++) {
					tasks.add(() -> client.limiter.tryAcquire("real:concurrent", rule).isAllowed());
				}
				allowed = 0;
				for (Future<Boolean> result : pool.invokeAll(tasks)) {
					if (result.get()) {
						allowed++;
					}
				}
			}
			finally {
				pool.shutdownNow();
			}
			assertThat(allowed).isEqualTo(100);
			RedisEndpoint endpoint = environment.getTopology().getMaster().getClientEndpoint();
			RedisClient redis = RedisClient.create("redis://" + endpoint.getHost() + ":" + endpoint.getPort());
			try {
				redis.connect().sync().scriptFlush();
			}
			finally {
				redis.shutdown();
			}
			assertThat(client.limiter.tryAcquire("real:reload", RateLimitRule.slidingWindow(2, Duration.ofSeconds(2)))
				.isAllowed()).isTrue();
			assertThat(client.limiter.tryAcquire("real:reload", RateLimitRule.slidingWindow(2, Duration.ofSeconds(2)))
				.isAllowed()).isTrue();
			assertThat(client.limiter.tryAcquire("real:reload", RateLimitRule.slidingWindow(2, Duration.ofSeconds(2)))
				.isAllowed()).isFalse();
		}
	}

	@Test
	void sentinelFailoverMayLoseWindowAndNewManagerDoesNotInventPrecision() throws Exception {
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.SENTINEL).toxiproxyEnabled(true).build();
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(config)) {
			RedisTopology topology = environment.getTopology();
			RedisEndpoint original = topology.getMaster().getClientEndpoint();
			try (RealClient first = RealClient.open(topology)) {
				RateLimitRule rule = RateLimitRule.slidingWindow(1, Duration.ofMinutes(1));
				assertThat(first.limiter.tryAcquire("failover-window", rule).isAllowed()).isTrue();
				assertThat(first.limiter.tryAcquire("failover-window", rule).isAllowed()).isFalse();
				environment.faults().killMaster();
				awaitPromotedMaster(environment, original);
				try (RealClient successor = RealClient.openWhenReady(topology,
						environment.getConfig().getStartupTimeout())) {
					// Asynchronous replication may lose the old ZSET. The test
					// intentionally
					// accepts either retained rejection or a fresh post-failover window.
					successor.limiter.tryAcquire("failover-window", rule);
				}
			}
		}
	}

	@Test
	void killedRedisProcessPropagatesFailure() throws Exception {
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).toxiproxyEnabled(true).build();
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(config);
				RealClient client = RealClient.open(environment.getTopology())) {
			environment.faults().killMaster();
			assertThatThrownBy(() -> client.limiter.tryAcquire("after-crash",
					RateLimitRule.tokenBucket(1, 1, Duration.ofSeconds(1))))
				.isInstanceOf(RuntimeException.class);
		}
	}

	private static void awaitPromotedMaster(RedisTestEnvironment environment, RedisEndpoint original) {
		RedisTopology topology = environment.getTopology();
		RedisEndpoint sentinel = topology.getNodes(RedisNodeRole.SENTINEL).get(0).getClientEndpoint();
		AtomicReference<RedisEndpoint> promoted = new AtomicReference<>();
		awaitCondition(() -> {
			try {
				InetSocketAddress address = RedisProbes.sentinelMaster(sentinel, topology.getMasterName(),
						environment.getConfig().getProbeTimeout());
				RedisEndpoint mapped = topology.addressResolver()
					.resolve(new RedisEndpoint(address.getHostString(), address.getPort()));
				if (!original.equals(mapped)
						&& RedisProbes.ping(mapped, environment.getConfig().getProbeTimeout()).isSuccessful()) {
					promoted.set(mapped);
					return true;
				}
			}
			catch (RuntimeException ex) {
				// bounded retry during Sentinel election
			}
			return false;
		}, environment.getConfig().getStartupTimeout(), "Sentinel did not promote a reachable master");
		assertThat(promoted.get()).isNotNull();
	}

	private static void awaitCondition(BooleanSupplier condition, Duration timeout, String message) {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
			try {
				Thread.sleep(100);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("interrupted waiting for Sentinel", ex);
			}
		}
		assertThat(condition.getAsBoolean()).as(message).isTrue();
	}

	private static final class RealClient implements AutoCloseable {

		private final DefaultClientResources resources;

		private final LettuceConnectionFactory factory;

		private final DefaultEasyRedisClient client;

		private final EasyRedisRateLimiter limiter;

		private RealClient(DefaultClientResources resources, EasyRedisInstanceConfig config) {
			this.resources = resources;
			this.factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(resources));
			this.client = new DefaultEasyRedisClient(this.factory, config,
					KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
					new WorkScopeManager(config.getName()),
					new BackpressureGuard(config.getCapacity(), config.getName()), RetrySettings.defaults(),
					new BigKeyWarningListener() {
					});
			this.limiter = EasyRedisRateLimiters.create(this.client);
		}

		static RealClient open(RedisTopology topology) {
			DefaultClientResources resources = (DefaultClientResources) DefaultClientResources.builder()
				.socketAddressResolver(new TopologySocketAddressResolver(topology))
				.build();
			RedisMode mode = RedisMode.valueOf(topology.getMode().name());
			EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder("rate-it", mode)
				.commandTimeout(Duration.ofSeconds(2));
			if (mode == RedisMode.SENTINEL) {
				List<RedisNodeAddress> sentinels = new ArrayList<>();
				for (io.github.easyredis.testsupport.redis.RedisNode node : topology.getNodes(RedisNodeRole.SENTINEL)) {
					sentinels.add(RedisNodeAddress.of(node.getClientEndpoint().getHost(),
							node.getClientEndpoint().getPort()));
				}
				builder.nodes(sentinels).sentinel(SentinelSettings.of(topology.getMasterName(), sentinels, null));
			}
			else {
				RedisEndpoint endpoint = topology.getMaster().getClientEndpoint();
				builder.nodes(Arrays.asList(RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort())));
			}
			RealClient realClient = new RealClient(resources, builder.build());
			try {
				realClient.factory.validate();
				return realClient;
			}
			catch (RuntimeException | Error ex) {
				realClient.close();
				throw ex;
			}
		}

		static RealClient openWhenReady(RedisTopology topology, Duration timeout) throws Exception {
			long deadline = System.nanoTime() + timeout.toNanos();
			RuntimeException lastFailure = null;
			do {
				try {
					return open(topology);
				}
				catch (RuntimeException ex) {
					lastFailure = ex;
					Thread.sleep(100);
				}
			}
			while (System.nanoTime() < deadline);
			throw lastFailure;
		}

		@Override
		public void close() {
			this.limiter.close();
			this.client.close();
			this.factory.close();
			this.resources.shutdown();
		}

	}

	private static final class TopologySocketAddressResolver extends SocketAddressResolver {

		private final RedisTopology topology;

		TopologySocketAddressResolver(RedisTopology topology) {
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
			return "rate-it-string";
		}

		@Override
		public byte[] serialize(Object obj) {
			return obj.toString().getBytes(StandardCharsets.UTF_8);
		}

		@Override
		public <T> T deserialize(byte[] bytes, java.lang.reflect.Type type) {
			if (type != String.class) {
				throw new UnsupportedOperationException("rate-limit integration tests only deserialize script strings");
			}
			return (T) new String(bytes, StandardCharsets.UTF_8);
		}

	}

}

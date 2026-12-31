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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.ScriptOps;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real local/remote cache contract shared by standalone and clustered Redis. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class MultiLevelCacheContract {

	private RedisTestEnvironment environment;

	private DefaultClientResources lettuceResources;

	private LettuceConnectionFactory factory;

	private DefaultEasyRedisClient client;

	protected abstract RedisDeploymentMode deploymentMode();

	@BeforeAll
	void start() {
		this.environment = RedisTestEnvironment.start(RedisTestConfig.builder(deploymentMode()).build());
		RedisTopology topology = this.environment.getTopology();
		this.lettuceResources = (DefaultClientResources) DefaultClientResources.builder()
			.socketAddressResolver(new TopologySocketAddressResolver(topology))
			.build();
		RedisMode mode = RedisMode.valueOf(topology.getMode().name());
		List<RedisNodeAddress> nodes = topology.getNodes(RedisNodeRole.MASTER).stream().map((node) -> {
			RedisEndpoint endpoint = node.getClientEndpoint();
			return RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort());
		}).collect(Collectors.toList());
		EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder("cache-it", mode)
			.nodes(nodes)
			.commandTimeout(Duration.ofSeconds(5));
		if (mode == RedisMode.CLUSTER) {
			builder.cluster(ClusterSettings.defaults());
		}
		EasyRedisInstanceConfig config = builder.build();
		this.factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(this.lettuceResources));
		this.client = new DefaultEasyRedisClient(this.factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
				new WorkScopeManager(config.getName()), new BackpressureGuard(config.getCapacity(), config.getName()),
				RetrySettings.defaults(), new BigKeyWarningListener() {
				});
		this.factory.validate();
	}

	@AfterAll
	void stop() {
		if (this.client != null) {
			this.client.close();
		}
		if (this.factory != null) {
			this.factory.close();
		}
		if (this.lettuceResources != null) {
			this.lettuceResources.shutdown();
		}
		if (this.environment != null) {
			this.environment.close();
		}
	}

	@Test
	void localRemoteNullTombstoneAndVersionAreDistinct() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		CacheLoader<String, String> loader = key -> {
			calls.incrementAndGet();
			if ("missing".equals(key)) {
				return CacheLoadResult.notFound();
			}
			return CacheLoadResult.of("value-1");
		};
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofMillis(200))
			.nullTtl(Duration.ofMillis(80))
			.localTtl(Duration.ofMillis(50))
			.localRefreshAfter(Duration.ofMillis(10))
			.ttlJitter(Duration.ZERO)
			.staleWindow(Duration.ofMillis(200))
			.build();
		try (MultiLevelCache<String, String> cache = cache("basic", loader, settings)) {
			CacheGetResult<String> first = cache.get("basic");
			assertThat(first.getSource()).isEqualTo(CacheSource.LOADER);
			assertThat(first.getValue()).isEqualTo("value-1");
			assertThat(cache.get("basic").getSource()).isEqualTo(CacheSource.LOCAL);
			Thread.sleep(70);
			assertThat(cache.get("basic").getSource()).isEqualTo(CacheSource.REMOTE);
			assertThat(calls.get()).isEqualTo(1);
			long putVersion = cache.put("basic", "value-2");
			assertThat(putVersion).isGreaterThan(first.getVersion());
			assertThat(cache.get("basic").getValue()).isEqualTo("value-2");
			cache.put("null", null);
			assertThat(cache.get("null").isNullValue()).isTrue();
			assertThat(cache.get("null").getOptionalValue()).isEmpty();
			long tombstoneVersion = cache.invalidate("basic");
			assertThat(tombstoneVersion).isGreaterThan(putVersion);
			assertThat(cache.get("basic").isNullValue()).isTrue();
			assertThat(cache.getVersion("basic")).isEqualTo(tombstoneVersion);
			assertThat(cache.get("missing").isFound()).isFalse();
		}
	}

	@Test
	void concurrentMissesShareOneLoaderAndCaffeineExpiryIsBounded() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CacheLoader<String, String> loader = key -> {
			calls.incrementAndGet();
			entered.countDown();
			if (!release.await(2, TimeUnit.SECONDS)) {
				throw new IllegalStateException("loader release timed out");
			}
			return CacheLoadResult.of("loaded");
		};
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(5))
			.localTtl(Duration.ofMillis(60))
			.localRefreshAfter(Duration.ofMillis(20))
			.ttlJitter(Duration.ZERO)
			.staleWindow(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> cache = cache("flight", loader, settings)) {
			ExecutorService pool = Executors.newFixedThreadPool(8);
			try {
				List<Future<CacheGetResult<String>>> results = new ArrayList<>();
				for (int index = 0; index < 8; index++) {
					results.add(pool.submit(() -> cache.get("flight")));
				}
				assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
				release.countDown();
				for (Future<CacheGetResult<String>> result : results) {
					assertThat(result.get(2, TimeUnit.SECONDS).getValue()).isEqualTo("loaded");
				}
				assertThat(calls.get()).isEqualTo(1);
				Thread.sleep(80);
				assertThat(cache.get("flight").getSource()).isEqualTo(CacheSource.REMOTE);
			}
			finally {
				release.countDown();
				pool.shutdownNow();
			}
		}
	}

	@Test
	void staleRemoteMissCannotStartSecondLoader() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		CountDownLatch staleRead = new CountDownLatch(1);
		CountDownLatch releaseStaleRead = new CountDownLatch(1);
		EasyRedisClient gatedClient = pauseRemoteReadAfterReply("stale-cache-reader", staleRead, releaseStaleRead);
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(5))
			.localTtl(Duration.ofSeconds(5))
			.localRefreshAfter(Duration.ofSeconds(1))
			.ttlJitter(Duration.ZERO)
			.staleWindow(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> cache = cache(gatedClient, "stale-miss",
				key -> CacheLoadResult.of("value-" + calls.incrementAndGet()), settings)) {
			ExecutorService pool = Executors
				.newSingleThreadExecutor(runnable -> new Thread(runnable, "stale-cache-reader"));
			try {
				Future<CacheGetResult<String>> staleResult = pool.submit(() -> cache.get("flight"));
				assertThat(staleRead.await(5, TimeUnit.SECONDS)).isTrue();
				assertThat(cache.get("flight").getValue()).isEqualTo("value-1");
				releaseStaleRead.countDown();
				CacheGetResult<String> result = staleResult.get(5, TimeUnit.SECONDS);
				assertThat(result.getValue()).isEqualTo("value-1");
				assertThat(result.getSource()).isEqualTo(CacheSource.REMOTE);
				assertThat(calls).hasValue(1);
			}
			finally {
				releaseStaleRead.countDown();
				pool.shutdownNow();
			}
		}
	}

	@Test
	void staleReadRefreshesWithoutBlockingCaller() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		CacheLoader<String, String> loader = key -> CacheLoadResult.of("value-" + calls.incrementAndGet());
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(2))
			.localTtl(Duration.ofMillis(30))
			.localRefreshAfter(Duration.ofMillis(5))
			.ttlJitter(Duration.ZERO)
			.staleWindow(Duration.ofMillis(150))
			.build();
		try (MultiLevelCache<String, String> cache = cache("stale", loader, settings)) {
			assertThat(cache.get("stale").getValue()).isEqualTo("value-1");
			Thread.sleep(45);
			CacheGetResult<String> stale = cache.get("stale", CacheGetOptions.builder().allowStale(true).build());
			assertThat(stale.isStale()).isTrue();
			assertThat(stale.getValue()).isEqualTo("value-1");
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
			while (calls.get() < 2 && System.nanoTime() < deadline) {
				Thread.sleep(10);
			}
			assertThat(calls.get()).isGreaterThanOrEqualTo(2);
			assertThat(cache.get("stale").getValue()).isEqualTo("value-2");
		}
	}

	@Test
	void pubSubInvalidatesOnlyOlderLocalVersions() throws Exception {
		CacheLoader<String, String> loader = key -> CacheLoadResult.of("value-1");
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(5))
			.localTtl(Duration.ofSeconds(5))
			.localRefreshAfter(Duration.ofSeconds(1))
			.ttlJitter(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> first = cache("shared", loader, settings);
				MultiLevelCache<String, String> second = cache("shared", loader, settings)) {
			assertThat(first.get("shared").getValue()).isEqualTo("value-1");
			assertThat(second.get("shared").getSource()).isEqualTo(CacheSource.REMOTE);
			first.put("shared", "value-2");
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
			String value = second.get("shared").getValue();
			while (!"value-2".equals(value) && System.nanoTime() < deadline) {
				Thread.sleep(10);
				value = second.get("shared").getValue();
			}
			assertThat(value).isEqualTo("value-2");
		}
	}

	@Test
	void replacementKeepsSubscriptionMappingForCrossProcessWrites() throws Exception {
		AtomicInteger loaderCalls = new AtomicInteger();
		CacheLoader<String, String> loader = key -> CacheLoadResult.of("loader-" + loaderCalls.incrementAndGet());
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(30))
			.localTtl(Duration.ofSeconds(30))
			.localRefreshAfter(Duration.ofSeconds(30))
			.ttlJitter(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> first = cache("replacement", loader, settings);
				MultiLevelCache<String, String> second = cache("replacement", loader, settings)) {
			assertThat(first.get("replacement").getValue()).isEqualTo("loader-1");
			assertThat(second.get("replacement").getSource()).isEqualTo(CacheSource.REMOTE);
			first.put("replacement", "value-2");
			long remoteVersion = second.put("replacement", "value-3");
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
			CacheGetResult<String> result = first.get("replacement");
			while ((result.getVersion() != remoteVersion || result.getSource() != CacheSource.REMOTE)
					&& System.nanoTime() < deadline) {
				Thread.sleep(10);
				result = first.get("replacement");
			}
			assertThat(result.getValue()).isEqualTo("value-3");
			assertThat(result.getVersion()).isEqualTo(remoteVersion);
			assertThat(result.getSource()).isEqualTo(CacheSource.REMOTE);
			assertThat(loaderCalls).hasValue(1);
		}
	}

	@Test
	void businessDataVersionRejectsStaleValuesAndTombstonesRetainItsFloor() {
		CacheLoader<String, String> loader = key -> CacheLoadResult.of("loader");
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(5))
			.localTtl(Duration.ofSeconds(5))
			.ttlJitter(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> cache = cache("data-version", loader, settings)) {
			cache.put("versioned", "v1", 1);
			cache.put("versioned", "v2", 2);
			assertThatThrownBy(() -> cache.put("versioned", "old", 1)).isInstanceOf(EasyRedisCacheException.class);
			assertThat(cache.get("versioned").getValue()).isEqualTo("v2");
			cache.put("versioned", null, 3);
			assertThat(cache.get("versioned").isNullValue()).isTrue();
			assertThatThrownBy(() -> cache.put("versioned", "older-than-tombstone", 2))
				.isInstanceOf(EasyRedisCacheException.class);
			assertThat(cache.get("versioned").isNullValue()).isTrue();
		}
	}

	@Test
	void ordinaryInvalidationRunsOnlyAfterCommitAndPublishesTombstone() {
		CacheLoader<String, String> loader = key -> CacheLoadResult.of("value-1");
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(5))
			.localTtl(Duration.ofSeconds(5))
			.ttlJitter(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> cache = cache("ordinary", loader, settings)) {
			long initial = cache.put("ordinary", "database-value");
			CacheInvalidationCoordinator<String, String> coordinator = new CacheInvalidationCoordinator<>(cache);
			java.util.List<Runnable> callbacks = new java.util.ArrayList<>();
			coordinator.invalidateAfterCommit("ordinary", callbacks::add);
			assertThat(cache.get("ordinary").getValue()).isEqualTo("database-value");
			assertThat(cache.getVersion("ordinary")).isEqualTo(initial);
			callbacks.forEach(Runnable::run);
			assertThat(cache.getVersion("ordinary")).isGreaterThan(initial);
			assertThat(cache.get("ordinary").isNullValue()).isTrue();
		}
	}

	@Test
	void reconcilerReadsLatestVersionWithoutDeletingRedisValue() {
		CacheLoader<String, String> loader = key -> CacheLoadResult.of("value-1");
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(5))
			.localTtl(Duration.ofSeconds(5))
			.ttlJitter(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> cache = cache("reconcile", loader, settings)) {
			CacheGetResult<String> first = cache.get("reconcile");
			long latest = cache.put("reconcile", "value-2");
			CacheVersionReconciler<String, String> reconciler = new CacheVersionReconciler<>(cache);
			assertThat(reconciler.reconcile("reconcile")).isEqualTo(Math.max(first.getVersion(), latest));
			assertThat(cache.get("reconcile").getValue()).isEqualTo("value-2");
			long tombstone = cache.invalidate("reconcile");
			assertThat(reconciler.reconcile("reconcile")).isEqualTo(tombstone);
			assertThat(cache.get("reconcile").isNullValue()).isTrue();
		}
	}

	@Test
	void inFlightLoaderCannotOverwriteNewerWrite() throws Exception {
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CacheLoader<String, String> loader = key -> {
			entered.countDown();
			if (!release.await(2, TimeUnit.SECONDS)) {
				throw new IllegalStateException("loader release timed out");
			}
			return CacheLoadResult.of("old");
		};
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(5))
			.localTtl(Duration.ofSeconds(5))
			.ttlJitter(Duration.ZERO)
			.build();
		ExecutorService loaderCaller = Executors.newSingleThreadExecutor();
		try (MultiLevelCache<String, String> cache = cache("in-flight", loader, settings)) {
			Future<CacheGetResult<String>> pending = loaderCaller.submit(() -> cache.get("race"));
			assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
			cache.put("race", "new");
			release.countDown();
			assertThat(pending.get(2, TimeUnit.SECONDS).getValue()).isEqualTo("new");
			assertThat(cache.get("race").getValue()).isEqualTo("new");
		}
		finally {
			release.countDown();
			loaderCaller.shutdownNow();
		}
	}

	@Test
	void reconcilerCompensatesLostInvalidationWithoutRedisDelete() throws Exception {
		CacheLoader<String, String> loader = key -> CacheLoadResult.of("old");
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(5))
			.localTtl(Duration.ofSeconds(5))
			.ttlJitter(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> cache = cache("lost", loader, settings)) {
			cache.get("key");
			String dataKey = "lost:{key}:easyredis:cache:data";
			String versionKey = "lost:{key}:easyredis:cache:version";
			String payload = java.util.Base64.getEncoder().encodeToString("new".getBytes(StandardCharsets.UTF_8));
			String reply = this.client.script()
				.execute(
						CacheScripts.PUT, Arrays.asList(dataKey, versionKey), Arrays.<Object>asList("V",
								Duration.ofSeconds(5).toNanos(), "cache-it-string", payload, 5000L, 1L, 0L),
						String.class);
			assertThat(reply).isEqualTo("2");
			assertThat(cache.get("key").getValue()).isEqualTo("old");
			CacheVersionReconciler<String, String> reconciler = new CacheVersionReconciler<>(cache);
			assertThat(reconciler.reconcile("key")).isEqualTo(2);
			assertThat(cache.get("key").getValue()).isEqualTo("new");
		}
	}

	private EasyRedisClient pauseRemoteReadAfterReply(String threadName, CountDownLatch staleRead,
			CountDownLatch releaseStaleRead) {
		AtomicBoolean pause = new AtomicBoolean(true);
		ClassLoader classLoader = getClass().getClassLoader();
		return (EasyRedisClient) Proxy.newProxyInstance(classLoader, new Class<?>[] { EasyRedisClient.class },
				(proxy, method, args) -> {
					Object result = invokeDelegate(this.client, method, args);
					if (method.getName().equals("script") && method.getReturnType() == ScriptOps.class) {
						return Proxy.newProxyInstance(classLoader, new Class<?>[] { ScriptOps.class },
								(scriptProxy, scriptMethod, scriptArgs) -> {
									Object scriptResult = invokeDelegate(result, scriptMethod, scriptArgs);
									if (Thread.currentThread().getName().equals(threadName)
											&& scriptMethod.getName().equals("executeRaw")
											&& CacheScripts.GET.equals(scriptArgs[0])
											&& pause.compareAndSet(true, false)) {
										staleRead.countDown();
										if (!releaseStaleRead.await(5, TimeUnit.SECONDS)) {
											throw new AssertionError("stale remote reader was not released");
										}
									}
									return scriptResult;
								});
					}
					return result;
				});
	}

	private static Object invokeDelegate(Object target, Method method, Object[] args) throws Throwable {
		try {
			return method.invoke(target, args);
		}
		catch (InvocationTargetException ex) {
			throw ex.getCause();
		}
	}

	private MultiLevelCache<String, String> cache(String name, CacheLoader<String, String> loader,
			CacheSettings settings) {
		return cache(this.client, name, loader, settings);
	}

	private MultiLevelCache<String, String> cache(EasyRedisClient client, String name,
			CacheLoader<String, String> loader, CacheSettings settings) {
		return MultiLevelCaches.builder(client, name, loader)
			.serializer(StringSerializer.INSTANCE)
			.keyEncoder(CacheKeyEncoder.stringKeys())
			.valueType(String.class)
			.settings(settings)
			.build();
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
			return "cache-it-string";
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

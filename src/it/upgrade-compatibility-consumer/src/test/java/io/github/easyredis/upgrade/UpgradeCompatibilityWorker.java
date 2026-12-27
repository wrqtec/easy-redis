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
package io.github.easyredis.upgrade;

import java.nio.file.Path;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.easyredis.autoconfigure.boot3.EasyRedisAutoConfiguration;
import io.github.easyredis.autoconfigure.boot3.EasyRedisJacksonConfiguration;
import io.github.easyredis.autoconfigure.boot3.EasyRedisRefreshAutoConfiguration;
import io.github.easyredis.autoconfigure.boot3.EasyRedisRefreshTrigger;
import io.github.easyredis.bloom.BloomFilter;
import io.github.easyredis.bloom.BloomFilterSettings;
import io.github.easyredis.bloom.BloomFilters;
import io.github.easyredis.cache.CacheGetResult;
import io.github.easyredis.cache.CacheKeyEncoder;
import io.github.easyredis.cache.CacheLoadResult;
import io.github.easyredis.cache.CacheSettings;
import io.github.easyredis.cache.MultiLevelCache;
import io.github.easyredis.cache.MultiLevelCaches;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.EasyRedisRefreshResult;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.serializer.jackson.JacksonEasyRedisSerializer;
import io.github.easyredis.testsupport.redis.ContainerSocketAddressResolver;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.resource.ClientResources;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** One isolated old- or new-revision JVM participating in the rolling upgrade. */
public final class UpgradeCompatibilityWorker {

	private static final String STRING_KEY = "{er512}:string";

	private static final String CACHE_NAME = "{er512}:cache";

	private static final String CACHE_KEY = "shared";

	private static final String NULL_KEY = "nullable";

	private static final String BLOOM_NAME = "{er512}:bloom";

	private final String mode;

	private final String side;

	private final String revision;

	private final String commit;

	private final RedisTopology topology;

	private final UpgradeCompatibilityWorkerClient files;

	private final AtomicInteger loaderCalls = new AtomicInteger();

	private final Map<String, Object> configuration = new HashMap<>();

	private UpgradeCompatibilityWorker(Properties properties) throws IOException {
		this.mode = required(properties, "mode");
		this.side = required(properties, "side");
		this.revision = required(properties, "revision");
		this.commit = required(properties, "commit");
		this.topology = UpgradeCompatibilityTopology
			.read(Path.of(required(properties, "topologyFile")).toAbsolutePath().normalize());
		Path evidenceDir = Path.of(required(properties, "evidenceDir")).toAbsolutePath().normalize();
		long timeoutSeconds = Long.parseLong(properties.getProperty("easyredis.upgrade.stageTimeoutSeconds", "180"));
		this.files = new UpgradeCompatibilityWorkerClient(evidenceDir, Duration.ofSeconds(timeoutSeconds));
		if (!"old".equals(this.side) && !"new".equals(this.side)) {
			throw new IllegalArgumentException("side must be old or new");
		}
	}

	public static void main(String[] args) {
		UpgradeCompatibilityWorker worker = null;
		try {
			worker = new UpgradeCompatibilityWorker(System.getProperties());
			Properties result = worker.run();
			result.setProperty("status", "PASS");
			worker.files.report(worker.reportFilename(), result);
		}
		catch (Throwable ex) {
			ex.printStackTrace(System.err);
			if (worker != null) {
				try {
					worker.files.report(worker.reportFilename(), UpgradeCompatibilityWorkerClient.properties("status",
							"FAIL", "mode", worker.mode, "side", worker.side, "failure", ex.toString()));
				}
				catch (Exception reportFailure) {
					ex.addSuppressed(reportFailure);
				}
			}
			System.exit(1);
		}
	}

	private Properties run() throws Exception {
		Properties result = commonEvidence();
		this.configuration.put("easy.redis.mode", RedisMode.valueOf(this.topology.getMode().name()).propertyId());
		if (this.topology.getMode() == RedisDeploymentMode.SENTINEL) {
			this.configuration.put("easy.redis.sentinel.master", this.topology.getMasterName());
			this.configuration.put("easy.redis.sentinel.nodes",
					UpgradeCompatibilityTopology.endpoints(this.topology.getNodes(RedisNodeRole.SENTINEL)));
		}
		else {
			this.configuration.put("easy.redis.nodes",
					UpgradeCompatibilityTopology.endpoints(this.topology.getNodes()));
		}
		this.configuration.put("easy.redis.command-timeout", "2s");
		ClientResources resources = ClientResources.builder()
			.ioThreadPoolSize(2)
			.computationThreadPoolSize(2)
			.socketAddressResolver(new ContainerSocketAddressResolver(this.topology.addressResolver()))
			.build();
		try {
			try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
				context.getEnvironment()
					.getPropertySources()
					.addFirst(new MapPropertySource("er512-runtime", this.configuration));
				context.register(EasyRedisAutoConfiguration.class, EasyRedisRefreshAutoConfiguration.class,
						EasyRedisJacksonConfiguration.class);
				context.registerBean("easyRedisClientResources", EasyRedisClientResources.class,
						() -> EasyRedisClientResources.external(resources),
						(definition) -> definition.setDestroyMethodName(""));
				context.refresh();
				EasyRedisClient client = context.getBean(EasyRedisClient.class);
				JacksonEasyRedisSerializer serializer = JacksonEasyRedisSerializer.builder()
					.allowedTypePackages("java.lang", "java.util")
					.build();
				CacheSettings settings = CacheSettings.builder()
					.remoteTtl(Duration.ofMinutes(10))
					.ttlJitter(Duration.ZERO)
					.nullTtl(Duration.ofMinutes(10))
					.localTtl(Duration.ofMinutes(10))
					.localRefreshAfter(Duration.ofMinutes(10))
					.staleWindow(Duration.ZERO)
					.loaderThreads(1)
					.build();
				try (MultiLevelCache<String, String> cache = MultiLevelCaches
					.<String, String>builder(client, CACHE_NAME, key -> {
						this.loaderCalls.incrementAndGet();
						throw new IllegalStateException(
								"Loader must not be called for pre-populated compatibility data");
					})
					.serializer(serializer)
					.keyEncoder(CacheKeyEncoder.stringKeys())
					.valueType(String.class)
					.settings(settings)
					.build();
						BloomFilter bloom = BloomFilters.open(client, BLOOM_NAME,
								BloomFilterSettings.of(1000, 0.01, 7))) {
					switch (this.mode) {
						case "seed" -> seed(client, cache, bloom, result);
						case "upgrade" -> upgrade(client, cache, bloom, context, result);
						case "mixed-old" -> mixedOld(client, cache, bloom, result);
						case "mixed-new" -> mixedNew(client, cache, bloom, result);
						case "rollback" -> rollback(client, cache, bloom, result);
						default -> throw new IllegalArgumentException("Unknown mode: " + this.mode);
					}
				}
			}
			result.setProperty("loaderCalls", Integer.toString(this.loaderCalls.get()));
			if (this.loaderCalls.get() != 0) {
				throw new IllegalStateException("Compatibility data unexpectedly reached the cache loader");
			}
			return result;
		}
		finally {
			resources.shutdown(0, 5, TimeUnit.SECONDS).get(10, TimeUnit.SECONDS);
		}
	}

	private void seed(EasyRedisClient client, MultiLevelCache<String, String> cache, BloomFilter bloom,
			Properties result) throws IOException {
		client.string().set(STRING_KEY, "old-string");
		long cacheVersion = cache.put(CACHE_KEY, "old-value");
		long nullVersion = cache.put(NULL_KEY, null);
		require("old-value".equals(cache.get(CACHE_KEY).getValue()), "Old cache read-after-write failed");
		require(cache.get(NULL_KEY).isNullValue(), "Old null tombstone was not readable");
		require(bloom.add("old-member").isBitsChanged(), "Old Bloom insert was not a new bit");
		result.setProperty("cacheVersion", Long.toString(cacheVersion));
		result.setProperty("nullVersion", Long.toString(nullVersion));
		result.setProperty("oldWrite", "true");
		this.files.marker("seed.ready", "old write complete");
	}

	private void upgrade(EasyRedisClient client, MultiLevelCache<String, String> cache, BloomFilter bloom,
			AnnotationConfigApplicationContext context, Properties result) throws IOException {
		require("old-string".equals(client.string().get(STRING_KEY, String.class)),
				"New JVM could not read old string");
		CacheGetResult<String> oldCache = cache.get(CACHE_KEY);
		require("old-value".equals(oldCache.getValue()), "New JVM could not read old cache value");
		require(cache.get(NULL_KEY).isNullValue(), "New JVM could not read old null tombstone");
		require(bloom.mightContain("old-member"), "New JVM could not read old Bloom bits");
		client.string().set(STRING_KEY, "new-string");
		long newVersion = cache.put(CACHE_KEY, "new-value");
		require(newVersion > oldCache.getVersion(), "New cache write did not advance the version");
		require(bloom.add("new-member").isBitsChanged(), "New Bloom insert was not a new bit");
		verifyBootExpandContract(context, result);
		result.setProperty("oldWriteNewRead", "true");
		result.setProperty("newCacheVersion", Long.toString(newVersion));
		this.files.marker("upgrade.ready", "new read and write complete");
	}

	private void mixedOld(EasyRedisClient client, MultiLevelCache<String, String> cache, BloomFilter bloom,
			Properties result) throws Exception {
		require("new-value".equals(cache.get(CACHE_KEY).getValue()), "Mixed old JVM could not warm new value");
		awaitMixedCacheReady(client, result);
		this.files.marker("old-mixed.ready", "old cache warmed");
		this.files.awaitMarker("new-mixed.ready");
		long oldVersion = cache.put(CACHE_KEY, "old-mixed-value");
		this.files.marker("old-mixed.put.done", "cacheVersion=" + oldVersion);
		require(bloom.add("old-mixed-member").isBitsChanged(), "Old mixed Bloom insert was not a new bit");
		this.files.marker("old-bloom-added", "old mixed Bloom member added");
		String newWrite = this.files.awaitMarker("new-write.done");
		awaitCacheValue(cache, "new-mixed-value", newWrite);
		this.files.awaitMarker("new-bloom-added");
		require(bloom.mightContain("new-mixed-member"), "Old JVM missed new Bloom member");
		require(bloom.mightContain("old-member") && bloom.mightContain("new-member"),
				"Old JVM lost pre-existing Bloom state");
		result.setProperty("oldToNewCacheInvalidation", "true");
		result.setProperty("newToOldCacheInvalidation", "true");
		result.setProperty("bloomBidirectional", "true");
	}

	private void mixedNew(EasyRedisClient client, MultiLevelCache<String, String> cache, BloomFilter bloom,
			Properties result) throws Exception {
		require("new-value".equals(cache.get(CACHE_KEY).getValue()), "Mixed new JVM could not warm new value");
		awaitMixedCacheReady(client, result);
		this.files.marker("new-mixed.ready", "new cache warmed");
		String oldWrite = this.files.awaitMarker("old-mixed.put.done");
		awaitCacheValue(cache, "old-mixed-value", oldWrite);
		this.files.marker("old-write.observed", "new JVM observed old invalidation");
		this.files.awaitMarker("old-bloom-added");
		require(bloom.mightContain("old-mixed-member"), "New JVM missed old Bloom member");
		long newVersion = cache.put(CACHE_KEY, "new-mixed-value");
		this.files.marker("new-write.done", "cacheVersion=" + newVersion);
		require(bloom.add("new-mixed-member").isBitsChanged(), "New mixed Bloom insert was not a new bit");
		this.files.marker("new-bloom-added", "new mixed Bloom member added");
		result.setProperty("oldToNewCacheInvalidation", "true");
		result.setProperty("bloomBidirectional", "true");
	}

	private void rollback(EasyRedisClient client, MultiLevelCache<String, String> cache, BloomFilter bloom,
			Properties result) {
		require("new-string".equals(client.string().get(STRING_KEY, String.class)),
				"Fresh old JVM could not read new string");
		CacheGetResult<String> value = cache.get(CACHE_KEY);
		require("new-mixed-value".equals(value.getValue()), "Fresh old JVM could not read new mixed cache value");
		require(cache.get(NULL_KEY).isNullValue(), "Fresh old JVM could not read null tombstone");
		for (String member : new String[] { "old-member", "new-member", "old-mixed-member", "new-mixed-member" }) {
			require(bloom.mightContain(member), "Fresh old JVM lost Bloom member " + member);
		}
		cache.put("rollback-written-by-old", "rollback-value");
		require("rollback-value".equals(cache.get("rollback-written-by-old").getValue()),
				"Old JVM read-after-write failed during rollback");
		result.setProperty("newWriteOldRead", "true");
		result.setProperty("freshOldRollback", "true");
		result.setProperty("rollbackCacheVersion", Long.toString(value.getVersion()));
	}

	private void verifyBootExpandContract(AnnotationConfigApplicationContext context, Properties result) {
		this.configuration.put("easy.redis.command-timeout", "3s");
		this.configuration.put("easy.redis.slow-log.threshold", "25ms");
		EasyRedisRefreshTrigger trigger = context.getBean(EasyRedisRefreshTrigger.class);
		EasyRedisRefreshResult expanded = trigger.refresh();
		require(expanded.isSuccess() && expanded.isChanged(), "Boot 3 configuration expansion failed");
		require(expanded.getCurrentConfig().getInstance("default").getCommandTimeout().equals(Duration.ofSeconds(3)),
				"Boot 3 expansion did not rebind command timeout");
		require(expanded.getCurrentConfig()
			.getInstance("default")
			.getSlowLog()
			.getThreshold()
			.equals(Duration.ofMillis(25)), "Boot 3 expansion did not rebind slow-log threshold");
		this.configuration.put("easy.redis.command-timeout", "4s");
		this.configuration.remove("easy.redis.slow-log.threshold");
		EasyRedisRefreshResult contracted = trigger.refresh();
		require(contracted.isSuccess() && contracted.isChanged(), "Boot 3 configuration contraction failed");
		require(contracted.getCurrentConfig().getInstance("default").getCommandTimeout().equals(Duration.ofSeconds(4)),
				"Boot 3 contraction did not rebind command timeout");
		result.setProperty("boot3ExpandContract", "true");
		result.setProperty("expandedCommandTimeout", "3s");
		result.setProperty("contractedCommandTimeout", "4s");
	}

	private void awaitMixedCacheReady(EasyRedisClient client, Properties result) throws Exception {
		if (this.topology.getMode() == RedisDeploymentMode.CLUSTER) {
			String peer = "old".equals(this.side) ? "new" : "old";
			this.files.marker(this.side + "-mixed.cache-ready",
					"synchronous subscribe and initial cache read complete");
			this.files.awaitMarker(peer + "-mixed.cache-ready");
			result.setProperty("cacheReadiness", "PEER_READY_PLUS_REAL_INVALIDATION");
			return;
		}
		result.setProperty("cacheSubscriptionSubscribers", Long.toString(awaitCacheSubscriptions(client)));
		result.setProperty("cacheReadiness", "TWO_SUBSCRIBERS");
	}

	private long awaitCacheSubscriptions(EasyRedisClient client) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		long subscribers = 0;
		while (System.nanoTime() < deadline) {
			subscribers = client.pubSub()
				.publish(CACHE_NAME + ":easyredis:cache:invalidate", "er512-subscription-ready:0");
			if (subscribers >= 2) {
				return subscribers;
			}
			Thread.sleep(50);
		}
		throw new IllegalStateException(this.side + " JVM observed only " + subscribers
				+ " ready cache subscriptions; both revision subscriptions are required before mixed writes");
	}

	private void awaitCacheValue(MultiLevelCache<String, String> cache, String expected, String writeEvidence)
			throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		CacheGetResult<String> last = null;
		while (System.nanoTime() < deadline) {
			last = cache.get(CACHE_KEY);
			if (expected.equals(last.getValue())) {
				return;
			}
			Thread.sleep(50);
		}
		String observed = last == null ? "no reads" : "value=" + last.getValue() + ",version=" + last.getVersion()
				+ ",source=" + last.getSource() + ",stale=" + last.isStale();
		throw new IllegalStateException(this.side + " JVM did not observe cross-revision cache value " + expected
				+ " within 20 seconds; " + writeEvidence + "; last=[" + observed
				+ "]; long TTL prevents expiry from hiding a Pub/Sub failure");
	}

	private Properties commonEvidence() {
		Properties result = UpgradeCompatibilityWorkerClient.properties("mode", this.mode, "side", this.side,
				"revision", this.revision, "commit", this.commit, "formatVersion", "1", "realRedisMode",
				this.topology.getMode().name(), "redisUri",
				this.topology.getSeedEndpoint().toRedisUri(Duration.ofSeconds(10)).toString());
		result.setProperty("coreCodeSource",
				UpgradeCompatibilityWorkerClient.codeSource(EasyRedisClient.class, this.revision));
		result.setProperty("cacheCodeSource",
				UpgradeCompatibilityWorkerClient.codeSource(MultiLevelCaches.class, this.revision));
		result.setProperty("bloomCodeSource",
				UpgradeCompatibilityWorkerClient.codeSource(BloomFilters.class, this.revision));
		result.setProperty("serializerCodeSource",
				UpgradeCompatibilityWorkerClient.codeSource(JacksonEasyRedisSerializer.class, this.revision));
		result.setProperty("boot3CodeSource",
				UpgradeCompatibilityWorkerClient.codeSource(EasyRedisAutoConfiguration.class, this.revision));
		return result;
	}

	private String reportFilename() {
		return switch (this.mode) {
			case "seed" -> "old-seed.properties";
			case "upgrade" -> "new-upgrade.properties";
			case "mixed-old" -> "old-mixed-old.properties";
			case "mixed-new" -> "new-mixed-new.properties";
			case "rollback" -> "old-rollback.properties";
			default -> "unknown-stage.properties";
		};
	}

	private static String required(Properties properties, String suffix) {
		String value = properties.getProperty("easyredis.upgrade." + suffix);
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("Missing easyredis.upgrade." + suffix);
		}
		return value;
	}

	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new IllegalStateException(message);
		}
	}

}

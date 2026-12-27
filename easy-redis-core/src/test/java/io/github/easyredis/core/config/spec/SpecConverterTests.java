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
package io.github.easyredis.core.config.spec;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.HealthCheckSettings;
import io.github.easyredis.core.config.InstanceNames;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.config.PoolSettings;
import io.github.easyredis.core.config.ReadPreference;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.ScriptingSettings;
import io.github.easyredis.core.config.ShutdownSettings;
import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.policy.BigKeyMode;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.RequireTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link SpecConverter}: spec-to-registry conversion, default fallback,
 * primary resolution and cross-field validation (ER-140 core entry).
 */
class SpecConverterTests {

	private static RedisSpec standaloneSpec() {
		RedisSpec spec = new RedisSpec();
		spec.setMode("standalone");
		spec.setNodes(Collections.singletonList("10.0.0.1:6379"));
		return spec;
	}

	private static EasyRedisRegistryConfig convert(EasyRedisSpec spec) {
		return SpecConverter.toRegistryConfig(spec);
	}

	// ------------------------------------------------------------------
	// defaults and fallback
	// ------------------------------------------------------------------

	@Test
	void minimalSpecConvertsToFrameworkDefaults() {
		EasyRedisSpec spec = new EasyRedisSpec();
		spec.setMode("standalone");
		spec.setNodes(Collections.singletonList("10.0.0.1:6379"));
		EasyRedisRegistryConfig registry = convert(spec);
		EasyRedisInstanceConfig config = registry.getInstance(InstanceNames.DEFAULT);
		assertThat(config.getMode()).isEqualTo(RedisMode.STANDALONE);
		assertThat(config.getNodes()).containsExactly(RedisNodeAddress.of("10.0.0.1", 6379));
		assertThat(config.getDatabase()).isZero();
		assertThat(config.getCredentials().isPresent()).isFalse();
		assertThat(config.getReadPreference()).isEqualTo(ReadPreference.MASTER);
		assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
		assertThat(config.getCommandTimeout()).isEqualTo(Duration.ofSeconds(3));
		assertThat(config.getTls().isEnabled()).isFalse();
		assertThat(config.getCapacity()).isSameAs(CapacitySettings.defaults());
		assertThat(config.getPool()).isSameAs(PoolSettings.defaults());
		assertThat(config.getKeyPrefix()).isEmpty();
		assertThat(config.getChannelPrefix()).isEmpty();
		assertThat(config.getTtlPolicy()).isSameAs(TtlPolicy.defaults());
		assertThat(config.getScripting()).isSameAs(ScriptingSettings.defaults());
		assertThat(config.getMetrics()).isSameAs(MetricsSettings.defaults());
		assertThat(config.getSlowLog()).isSameAs(SlowLogSettings.defaults());
		assertThat(config.getHotKey().isEnabled()).isFalse();
		assertThat(config.getHotKey().getSampleRate()).isEqualTo(0.01);
		assertThat(config.getHealthCheck()).isSameAs(HealthCheckSettings.defaults());
		assertThat(config.getShutdown()).isSameAs(ShutdownSettings.defaults());
	}

	@Test
	void emptySpecHasNoInstances() {
		assertThatThrownBy(() -> convert(new EasyRedisSpec())).isInstanceOfSatisfying(
				EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_NO_NODES));
	}

	@Test
	void namedInstancesNeverInheritTopLevelValues() {
		EasyRedisSpec spec = new EasyRedisSpec();
		spec.setMode("standalone");
		spec.setNodes(Collections.singletonList("10.0.0.1:6379"));
		spec.setKeyPrefix("top:");
		RedisSpec cache = standaloneSpec();
		cache.setNodes(Collections.singletonList("10.0.0.2:6379"));
		spec.setInstances(Collections.singletonMap("cache", cache));
		EasyRedisRegistryConfig registry = convert(spec);
		assertThat(registry.getInstance(InstanceNames.DEFAULT).getKeyPrefix()).isEqualTo("top:");
		assertThat(registry.getInstance("cache").getKeyPrefix()).isEmpty();
	}

	@Test
	void hotKeySpecConvertsBoundedSamplingSettings() {
		RedisSpec redis = standaloneSpec();
		HotKeySpec hotKey = new HotKeySpec();
		hotKey.setEnabled(true);
		hotKey.setSampleRate(0.25);
		hotKey.setWindow(Duration.ofSeconds(30));
		hotKey.setMaxTrackedKeysPerBucket(64);
		hotKey.setTopN(5);
		hotKey.setMinSampleCount(2L);
		hotKey.setHmacSecret("0123456789abcdef-test-secret");
		redis.setHotKey(hotKey);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", redis));

		io.github.easyredis.core.config.HotKeySettings settings = convert(root).getInstance("cache").getHotKey();
		assertThat(settings.isEnabled()).isTrue();
		assertThat(settings.getSampleRate()).isEqualTo(0.25);
		assertThat(settings.getWindow()).isEqualTo(Duration.ofSeconds(30));
		assertThat(settings.getMaxTrackedKeysPerBucket()).isEqualTo(64);
		assertThat(settings.getTopN()).isEqualTo(5);
		assertThat(settings.getMinSampleCount()).isEqualTo(2);
		assertThat(settings.getHmacSecret()).isEqualTo("0123456789abcdef-test-secret".toCharArray());
	}

	@Test
	void enabledHotKeySpecRequiresSecret() {
		RedisSpec redis = standaloneSpec();
		HotKeySpec hotKey = new HotKeySpec();
		hotKey.setEnabled(true);
		redis.setHotKey(hotKey);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", redis));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex).hasMessageContaining("hmac-secret"));
	}

	// ------------------------------------------------------------------
	// multi-instance and primary resolution
	// ------------------------------------------------------------------

	@Test
	void defaultInstanceBecomesPrimaryWhenNoExplicitPrimary() {
		EasyRedisSpec spec = new EasyRedisSpec();
		spec.setMode("standalone");
		spec.setNodes(Collections.singletonList("10.0.0.1:6379"));
		spec.setInstances(Collections.singletonMap("cache", standaloneSpec()));
		EasyRedisRegistryConfig registry = convert(spec);
		assertThat(registry.hasPrimary()).isTrue();
		assertThat(registry.hasExplicitPrimary()).isFalse();
		assertThat(registry.getPrimaryName()).isEqualTo(InstanceNames.DEFAULT);
	}

	@Test
	void explicitPrimaryWinsAndMustExist() {
		EasyRedisSpec spec = new EasyRedisSpec();
		Map<String, RedisSpec> instances = new LinkedHashMap<>();
		instances.put("cache", standaloneSpec());
		instances.put("session", standaloneSpec());
		spec.setInstances(instances);
		spec.setPrimaryInstance("session");
		EasyRedisRegistryConfig registry = convert(spec);
		assertThat(registry.hasExplicitPrimary()).isTrue();
		assertThat(registry.getPrimaryName()).isEqualTo("session");
		assertThat(registry.getInstanceNames()).containsExactly("cache", "session");

		spec.setPrimaryInstance("ghost");
		assertThatThrownBy(() -> convert(spec)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_PRIMARY_INSTANCE_UNKNOWN));
	}

	@Test
	void reservedAndMalformedInstanceNamesAreRejected() {
		EasyRedisSpec spec = new EasyRedisSpec();
		spec.setInstances(Collections.singletonMap(InstanceNames.MANAGER, standaloneSpec()));
		assertThatThrownBy(() -> convert(spec)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_RESERVED_INSTANCE_NAME));

		spec.setInstances(Collections.singletonMap("Orders", standaloneSpec()));
		assertThatThrownBy(() -> convert(spec)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_INSTANCE_NAME));
	}

	// ------------------------------------------------------------------
	// minimal valid config per mode
	// ------------------------------------------------------------------

	@Test
	void masterReplicaMinimalConfig() {
		RedisSpec spec = standaloneSpec();
		spec.setMode("master-replica");
		spec.setNodes(Arrays.asList("10.0.0.1:6379", "10.0.0.2:6379"));
		spec.setReadPreference("replica");
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		EasyRedisInstanceConfig config = convert(root).getInstance("cache");
		assertThat(config.getMode()).isEqualTo(RedisMode.MASTER_REPLICA);
		assertThat(config.getReadPreference()).isEqualTo(ReadPreference.REPLICA);
		assertThat(config.getNodes()).hasSize(2);
	}

	@Test
	void sentinelMinimalConfig() {
		RedisSpec spec = new RedisSpec();
		spec.setMode("sentinel");
		SentinelSpec sentinel = new SentinelSpec();
		sentinel.setMaster("mymaster");
		sentinel.setNodes(Arrays.asList("10.0.1.1:26379", "10.0.1.2:26379"));
		spec.setSentinel(sentinel);
		spec.setSentinelPassword("s3cret");
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("session", spec));
		EasyRedisInstanceConfig config = convert(root).getInstance("session");
		assertThat(config.getMode()).isEqualTo(RedisMode.SENTINEL);
		assertThat(config.getSentinel().getMasterId()).isEqualTo("mymaster");
		assertThat(config.getSentinel().getNodes()).hasSize(2);
		assertThat(config.getSentinel().getSentinelCredentials().isPresent()).isTrue();
	}

	@Test
	void clusterMinimalConfigGetsDefaultClusterSettings() {
		RedisSpec spec = standaloneSpec();
		spec.setMode("cluster");
		spec.setNodes(Arrays.asList("10.0.2.1:6379", "10.0.2.2:6379"));
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		EasyRedisInstanceConfig config = convert(root).getInstance("cache");
		assertThat(config.getMode()).isEqualTo(RedisMode.CLUSTER);
		assertThat(config.getCluster()).isNotNull();
		assertThat(config.getCluster().getMaxRedirects()).isEqualTo(ClusterSettings.DEFAULT_MAX_REDIRECTS);
		assertThat(config.getCluster().getCrossSlotPolicy()).isEqualTo(CrossSlotPolicy.STRICT);
	}

	// ------------------------------------------------------------------
	// cross-field validation: messages must name the property
	// ------------------------------------------------------------------

	@Test
	void sentinelWithoutMasterFailsWithPropertyName() {
		RedisSpec spec = new RedisSpec();
		spec.setMode("sentinel");
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("session", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
			assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_SENTINEL_MASTER_REQUIRED);
			assertThat(ex.getMessage()).contains("easy.redis.instances.session.sentinel.master");
		});
	}

	@Test
	void sentinelWithoutSentinelNodesFailsWithPropertyName() {
		RedisSpec spec = new RedisSpec();
		spec.setMode("sentinel");
		SentinelSpec sentinel = new SentinelSpec();
		sentinel.setMaster("mymaster");
		spec.setSentinel(sentinel);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("session", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
			assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_NO_NODES);
			assertThat(ex.getMessage()).contains("easy.redis.instances.session.sentinel.nodes");
		});
	}

	@Test
	void sentinelModeRejectsDataNodesAndSuggestsFix() {
		RedisSpec spec = new RedisSpec();
		spec.setMode("sentinel");
		spec.setNodes(Collections.singletonList("10.0.1.1:26379"));
		SentinelSpec sentinel = new SentinelSpec();
		sentinel.setMaster("mymaster");
		sentinel.setNodes(Collections.singletonList("10.0.1.2:26379"));
		spec.setSentinel(sentinel);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("session", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getMessage()).contains("easy.redis.instances.session.nodes")
					.contains("sentinel.nodes"));
	}

	@Test
	void clusterWithoutNodesFailsWithPropertyName() {
		RedisSpec spec = new RedisSpec();
		spec.setMode("cluster");
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
			assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_NO_NODES);
			assertThat(ex.getMessage()).contains("easy.redis.instances.cache.nodes");
		});
	}

	@Test
	void clusterRejectsNonZeroDatabase() {
		RedisSpec spec = standaloneSpec();
		spec.setMode("cluster");
		spec.setDatabase(3);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
			assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_CLUSTER_DATABASE);
			assertThat(ex.getMessage()).contains("easy.redis.instances.cache.database");
		});
	}

	@Test
	void standaloneRejectsReplicaReads() {
		RedisSpec spec = standaloneSpec();
		spec.setReadPreference("prefer-replica");
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
			assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_READ_PREFERENCE_UNSUPPORTED);
			assertThat(ex.getMessage()).contains("easy.redis.instances.cache.read-preference");
		});
	}

	@Test
	void sentinelSectionUnderWrongModeIsRejected() {
		RedisSpec spec = standaloneSpec();
		SentinelSpec sentinel = new SentinelSpec();
		sentinel.setMaster("mymaster");
		spec.setSentinel(sentinel);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getMessage()).contains("easy.redis.instances.cache.sentinel"));
	}

	@Test
	void clusterSectionUnderWrongModeIsRejected() {
		RedisSpec spec = standaloneSpec();
		ClusterSpec cluster = new ClusterSpec();
		cluster.setMaxRedirects(3);
		spec.setCluster(cluster);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getMessage()).contains("easy.redis.instances.cache.cluster"));
	}

	@Test
	void usernameWithoutPasswordIsRejected() {
		RedisSpec spec = standaloneSpec();
		spec.setUsername("app");
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getMessage()).contains("easy.redis.instances.cache.username"));
	}

	@Test
	void invalidNodeAddressNamesTheProperty() {
		RedisSpec spec = standaloneSpec();
		spec.setNodes(Collections.singletonList("no-port"));
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
			assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_VALUE);
			assertThat(ex.getMessage()).contains("easy.redis.instances.cache.nodes");
		});
	}

	// ------------------------------------------------------------------
	// duration / enum parsing
	// ------------------------------------------------------------------

	@Test
	void durationsPassThroughAndEnumsAreCaseInsensitive() {
		RedisSpec spec = standaloneSpec();
		spec.setMode("Master-Replica");
		spec.setConnectTimeout(Duration.ofMillis(700));
		spec.setCommandTimeout(Duration.ofSeconds(5));
		spec.setReadPreference("PREFER-REPLICA");
		spec.setTtlPolicy("Warn");
		spec.setBigKeyPolicy("REJECT");
		ClusterSpec cluster = new ClusterSpec();
		cluster.setCrossSlotPolicy("auto");
		spec.setMode("cluster");
		spec.setReadPreference(null);
		spec.setCluster(cluster);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		EasyRedisInstanceConfig config = convert(root).getInstance("cache");
		assertThat(config.getMode()).isEqualTo(RedisMode.CLUSTER);
		assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofMillis(700));
		assertThat(config.getCommandTimeout()).isEqualTo(Duration.ofSeconds(5));
		assertThat(config.getTtlPolicy().getRequireTtl()).isEqualTo(RequireTtlMode.WARN);
		assertThat(config.getTtlPolicy().getExistingTtl()).isEqualTo(ExistingTtlMode.PRESERVE);
		assertThat(config.getBigKeyPolicy().getMode()).isEqualTo(BigKeyMode.REJECT);
		assertThat(config.getCluster().getCrossSlotPolicy()).isEqualTo(CrossSlotPolicy.AUTO);
	}

	@Test
	void unknownEnumValuesListValidChoices() {
		RedisSpec spec = standaloneSpec();
		spec.setReadPreference("slaves");
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getMessage()).contains("read-preference")
					.contains("master, replica, prefer-replica"));

		RedisSpec badMode = standaloneSpec();
		badMode.setMode("sentinal");
		root.setInstances(Collections.singletonMap("cache", badMode));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_VALUE));

		RedisSpec badTtl = standaloneSpec();
		badTtl.setTtlPolicy("sometimes");
		root.setInstances(Collections.singletonMap("cache", badTtl));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getMessage()).contains("ttl-policy").contains("off, warn, reject"));
	}

	// ------------------------------------------------------------------
	// nested settings conversion
	// ------------------------------------------------------------------

	@Test
	void partialNestedSpecsKeepDefaultsForUnsetFields() {
		RedisSpec spec = standaloneSpec();
		PoolSpec pool = new PoolSpec();
		pool.setMaxActive(64);
		spec.setPool(pool);
		CapacitySpec capacity = new CapacitySpec();
		capacity.setMaxInFlight(64);
		spec.setCapacity(capacity);
		MetricsSpec metrics = new MetricsSpec();
		metrics.setEnabled(false);
		spec.setMetrics(metrics);
		ShutdownSpec shutdown = new ShutdownSpec();
		shutdown.setDrainTimeout(Duration.ofSeconds(5));
		spec.setShutdown(shutdown);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		EasyRedisInstanceConfig config = convert(root).getInstance("cache");
		assertThat(config.getPool().getMaxActive()).isEqualTo(64);
		assertThat(config.getPool().getMaxIdle()).isEqualTo(PoolSettings.DEFAULT_MAX_IDLE);
		assertThat(config.getCapacity().getMaxInFlight()).isEqualTo(64);
		assertThat(config.getCapacity().getMaxQueuedBytes()).isEqualTo(CapacitySettings.DEFAULT_MAX_QUEUED_BYTES);
		assertThat(config.getMetrics().isEnabled()).isFalse();
		assertThat(config.getMetrics().isPercentileHistogram()).isTrue();
		assertThat(config.getShutdown().getDrainTimeout()).isEqualTo(Duration.ofSeconds(5));
	}

	@Test
	void tlsConversionHonoursVerifyPeer() {
		RedisSpec spec = standaloneSpec();
		TlsSpec tls = new TlsSpec();
		tls.setEnabled(true);
		spec.setTls(tls);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		EasyRedisInstanceConfig config = convert(root).getInstance("cache");
		assertThat(config.getTls().isEnabled()).isTrue();
		assertThat(config.getTls().isHostnameVerification()).isTrue();

		tls.setVerifyPeer(false);
		config = convert(root).getInstance("cache");
		assertThat(config.getTls().isHostnameVerification()).isFalse();
	}

	@Test
	void slowLogInvalidValuesAreWrappedWithPropertyPath() {
		RedisSpec spec = standaloneSpec();
		SlowLogSpec slowLog = new SlowLogSpec();
		slowLog.setSampleRate(2.0d);
		spec.setSlowLog(slowLog);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(Collections.singletonMap("cache", spec));
		assertThatThrownBy(() -> convert(root)).isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
			assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_VALUE);
			assertThat(ex.getMessage()).contains("easy.redis.instances.cache.slow-log");
		});
	}

	@Test
	void criticalFlagMapsThroughAndDefaultsToTrue() {
		// ER-144: instances are critical by default (a Redis outage must fail
		// readiness); an explicit critical=false opts an instance out
		RedisSpec nonCritical = standaloneSpec();
		nonCritical.setCritical(false);
		EasyRedisSpec root = new EasyRedisSpec();
		root.setMode("standalone");
		root.setNodes(Collections.singletonList("10.0.0.1:6379"));
		root.setInstances(Collections.singletonMap("cache", nonCritical));
		EasyRedisRegistryConfig registry = convert(root);
		assertThat(registry.getInstance(InstanceNames.DEFAULT).isCritical()).isTrue();
		assertThat(registry.getInstance("cache").isCritical()).isFalse();
	}

	@Test
	void bootSwitchesDoNotAffectConversion() {
		EasyRedisSpec spec = new EasyRedisSpec();
		spec.setEnabled(false);
		spec.setLegacyWarn(false);
		spec.setMode("standalone");
		spec.setNodes(Collections.singletonList("10.0.0.1:6379"));
		EasyRedisRegistryConfig registry = convert(spec);
		assertThat(registry.getInstanceNames()).containsExactly(InstanceNames.DEFAULT);
	}

}

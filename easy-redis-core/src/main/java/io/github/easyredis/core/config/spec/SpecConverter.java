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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.HealthCheckSettings;
import io.github.easyredis.core.config.HotKeySettings;
import io.github.easyredis.core.config.InstanceNames;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.config.PoolSettings;
import io.github.easyredis.core.config.ReadPreference;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.ScriptingSettings;
import io.github.easyredis.core.config.SentinelSettings;
import io.github.easyredis.core.config.ShutdownSettings;
import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.config.TlsSettings;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.policy.BigKeyMode;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.RequireTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;

/**
 * The single, shared conversion entry from the bindable {@link EasyRedisSpec} DTO tree to
 * the immutable, validated {@link EasyRedisRegistryConfig} runtime model (design §5.3 and
 * §6.2). Both Boot auto-configuration modules bind their property tree with the Spring
 * {@code Binder} and then call exactly this class, so binding-target conversion and
 * cross-field validation exist only once.
 *
 * <p>
 * Conversion rules:
 * <ul>
 * <li>{@code null} fields fall back to the corresponding {@code *Settings.defaults()} —
 * no default is ever hard-coded here or in the DTOs.</li>
 * <li>String enums are matched case-insensitively ({@code '-'} and {@code '_'} are
 * equivalent); unknown values fail with {@link EasyRedisErrorCode#CFG_INVALID_VALUE
 * CFG_INVALID_VALUE} and list the valid values.</li>
 * <li>The implicit {@code default} instance is created only when top-level connection
 * properties (mode, nodes or sentinel) are present; named instances never inherit
 * top-level values.</li>
 * <li>Cross-field invariants (sentinel master/nodes, nodes per mode, cluster database,
 * read preference vs. mode, sections under the wrong mode) are validated here with
 * actionable messages naming the offending property, feeding the Boot
 * {@code FailureAnalyzer} (design §6.3).</li>
 * </ul>
 *
 * <p>
 * {@code enabled} and {@code legacyWarn} are Boot-layer concerns (assembly switches) and
 * are intentionally not part of the runtime model; they are ignored here.
 *
 * @author Easy Redis contributors
 */
public final class SpecConverter {

	/**
	 * External property prefix, used to build actionable error messages.
	 */
	private static final String PREFIX = "easy.redis";

	private SpecConverter() {
	}

	/**
	 * Convert a bound spec tree into the immutable registry configuration.
	 * @param spec the bound spec, must not be {@code null}
	 * @return the validated registry configuration
	 * @throws EasyRedisConfigurationException when the spec is invalid; messages name the
	 * offending property and suggest the fix
	 */
	public static EasyRedisRegistryConfig toRegistryConfig(EasyRedisSpec spec) {
		if (spec == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"easy.redis spec must not be null — this is a framework bug, not a configuration problem");
		}
		List<EasyRedisInstanceConfig> configs = new ArrayList<>();
		if (hasTopLevelInstance(spec)) {
			configs.add(toInstanceConfig(InstanceNames.DEFAULT, spec, PREFIX));
		}
		Map<String, RedisSpec> instances = spec.getInstances();
		if (instances != null) {
			for (Map.Entry<String, RedisSpec> entry : instances.entrySet()) {
				String name = entry.getKey();
				InstanceNames.validate(name);
				RedisSpec instanceSpec = entry.getValue();
				if (instanceSpec == null) {
					throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, name,
							"instance '" + name + "' has an empty definition at " + PREFIX + ".instances." + name
									+ " — configure at least its mode and nodes");
				}
				configs.add(toInstanceConfig(name, instanceSpec, PREFIX + ".instances." + name));
			}
		}
		return EasyRedisRegistryConfig.of(configs, spec.getPrimaryInstance(),
				toClientResourcesSettings(spec.getClientResources()));
	}

	private static ClientResourcesSettings toClientResourcesSettings(ClientResourcesSpec spec) {
		ClientResourcesSettings.Builder builder = ClientResourcesSettings.builder();
		if (spec == null) {
			return builder.build();
		}
		if (spec.getIoThreads() != null) {
			builder.ioThreads(spec.getIoThreads());
		}
		if (spec.getComputationThreads() != null) {
			builder.computationThreads(spec.getComputationThreads());
		}
		if (spec.getShutdownQuietPeriod() != null) {
			builder.shutdownQuietPeriod(spec.getShutdownQuietPeriod());
		}
		if (spec.getShutdownTimeout() != null) {
			builder.shutdownTimeout(spec.getShutdownTimeout());
		}
		return builder.build();
	}

	private static boolean hasTopLevelInstance(EasyRedisSpec spec) {
		return spec.getMode() != null || !isEmpty(spec.getNodes()) || hasContent(spec.getSentinel());
	}

	private static EasyRedisInstanceConfig toInstanceConfig(String name, RedisSpec spec, String path) {
		RedisMode mode = (spec.getMode() != null) ? RedisMode.fromProperty(spec.getMode(), name) : RedisMode.STANDALONE;
		EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder(name, mode);
		applyTopology(name, spec, path, mode, builder);
		if (spec.getDatabase() != null) {
			if (mode == RedisMode.CLUSTER && spec.getDatabase() != 0) {
				throw invalid(name, EasyRedisErrorCode.CFG_CLUSTER_DATABASE, path + ".database",
						"cluster mode only supports database 0, got " + spec.getDatabase() + " for instance '" + name
								+ "' — remove the property or use SELECT on a non-cluster mode");
			}
			builder.database(spec.getDatabase());
		}
		builder.credentials(toCredentials(name, spec, path));
		ReadPreference readPreference = toReadPreference(name, spec.getReadPreference(), path + ".read-preference");
		if (mode == RedisMode.STANDALONE && readPreference != ReadPreference.MASTER) {
			throw invalid(name, EasyRedisErrorCode.CFG_READ_PREFERENCE_UNSUPPORTED, path + ".read-preference",
					"read-from-replica ('" + spec.getReadPreference() + "') is not meaningful in standalone mode"
							+ " (instance '" + name + "'); use master-replica, sentinel or cluster mode");
		}
		builder.readPreference(readPreference);
		if (spec.getConnectTimeout() != null) {
			builder.connectTimeout(spec.getConnectTimeout());
		}
		if (spec.getCommandTimeout() != null) {
			builder.commandTimeout(spec.getCommandTimeout());
		}
		if (spec.getKeyPrefix() != null) {
			builder.keyPrefix(spec.getKeyPrefix());
		}
		if (spec.getChannelPrefix() != null) {
			builder.channelPrefix(spec.getChannelPrefix());
		}
		builder.ttlPolicy(toTtlPolicy(name, spec.getTtlPolicy(), path + ".ttl-policy"));
		builder.bigKeyPolicy(toBigKeyPolicy(name, spec.getBigKeyPolicy(), path + ".big-key-policy"));
		builder.tls(toTls(name, spec.getTls(), path + ".tls"));
		builder.pool(toPool(name, spec.getPool(), path + ".pool"));
		builder.capacity(toCapacity(name, spec.getCapacity(), path + ".capacity"));
		builder.cluster(toCluster(name, spec.getCluster(), path + ".cluster"));
		builder.scripting(toScripting(spec.getScripting()));
		builder.metrics(toMetrics(spec.getMetrics()));
		builder.slowLog(toSlowLog(name, spec.getSlowLog(), path + ".slow-log"));
		builder.hotKey(toHotKey(name, spec.getHotKey(), path + ".hot-key"));
		builder.healthCheck(toHealthCheck(spec.getHealthCheck()));
		builder.shutdown(toShutdown(spec.getShutdown()));
		if (spec.getCritical() != null) {
			builder.critical(spec.getCritical());
		}
		return builder.build();
	}

	private static void applyTopology(String name, RedisSpec spec, String path, RedisMode mode,
			EasyRedisInstanceConfig.Builder builder) {
		if (mode == RedisMode.SENTINEL) {
			if (!isEmpty(spec.getNodes())) {
				throw invalid(name, EasyRedisErrorCode.CFG_NO_NODES, path + ".nodes",
						"sentinel mode discovers data nodes through the sentinels: move " + spec.getNodes() + " to "
								+ path + ".sentinel.nodes or switch " + path + ".mode away from sentinel");
			}
			SentinelSpec sentinel = spec.getSentinel();
			if (sentinel == null || isBlank(sentinel.getMaster())) {
				throw invalid(name, EasyRedisErrorCode.CFG_SENTINEL_MASTER_REQUIRED, path + ".sentinel.master",
						"sentinel mode requires the monitored master name: set " + path
								+ ".sentinel.master (e.g. mymaster) for instance '" + name + "'");
			}
			if (isEmpty(sentinel.getNodes())) {
				throw invalid(name, EasyRedisErrorCode.CFG_NO_NODES, path + ".sentinel.nodes",
						"sentinel mode requires at least one sentinel address: set " + path
								+ ".sentinel.nodes to a host:port list (usually port 26379)");
			}
			Credentials sentinelCredentials = toSentinelCredentials(name, spec.getSentinelPassword(),
					path + ".sentinel-password");
			builder.sentinel(SentinelSettings.of(sentinel.getMaster(),
					parseNodes(name, sentinel.getNodes(), path + ".sentinel.nodes"), sentinelCredentials));
		}
		else {
			if (hasContent(spec.getSentinel())) {
				throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, path + ".sentinel",
						"sentinel settings are only valid when mode=sentinel, but instance '" + name + "' uses mode "
								+ mode.propertyId() + " — remove " + path + ".sentinel or set " + path
								+ ".mode: sentinel");
			}
			if (spec.getSentinelPassword() != null) {
				throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, path + ".sentinel-password",
						"sentinel-password is only meaningful in sentinel mode (instance '" + name + "' uses mode "
								+ mode.propertyId() + ')');
			}
			if (isEmpty(spec.getNodes())) {
				throw invalid(name, EasyRedisErrorCode.CFG_NO_NODES, path + ".nodes",
						"at least one node address is required for " + mode.propertyId() + " instance '" + name
								+ "': set " + path + ".nodes to a host:port list — easy-redis never assumes localhost");
			}
			builder.nodes(parseNodes(name, spec.getNodes(), path + ".nodes"));
		}
		if (hasContent(spec.getCluster()) && mode != RedisMode.CLUSTER) {
			throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, path + ".cluster",
					"cluster settings are only valid when mode=cluster, but instance '" + name + "' uses mode "
							+ mode.propertyId() + " — remove " + path + ".cluster or set " + path + ".mode: cluster");
		}
	}

	private static List<RedisNodeAddress> parseNodes(String name, List<String> values, String property) {
		List<RedisNodeAddress> nodes = new ArrayList<>(values.size());
		for (String value : values) {
			try {
				nodes.add(RedisNodeAddress.parse(value));
			}
			catch (EasyRedisConfigurationException ex) {
				throw new EasyRedisConfigurationException(ex.getErrorCode(), name,
						"invalid node address in " + property + ": " + ex.getMessage(), ex);
			}
		}
		return nodes;
	}

	private static Credentials toCredentials(String name, RedisSpec spec, String path) {
		String username = spec.getUsername();
		String password = spec.getPassword();
		if (!isBlank(username) && isBlank(password)) {
			throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, path + ".username",
					"username requires a password: set " + path + ".password, or remove " + path
							+ ".username to use the default user");
		}
		if (isBlank(password)) {
			return Credentials.NONE;
		}
		return Credentials.of(isBlank(username) ? null : username.trim(), password.toCharArray());
	}

	private static Credentials toSentinelCredentials(String name, String sentinelPassword, String property) {
		if (isBlank(sentinelPassword)) {
			return Credentials.NONE;
		}
		return Credentials.of(null, sentinelPassword.toCharArray());
	}

	private static ReadPreference toReadPreference(String name, String value, String property) {
		if (isBlank(value)) {
			return ReadPreference.MASTER;
		}
		String normalized = normalizeEnum(value);
		for (ReadPreference preference : ReadPreference.values()) {
			if (preference.name().equals(normalized)) {
				return preference;
			}
		}
		throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, property,
				"unsupported read preference '" + value + "'; expected one of master, replica, prefer-replica");
	}

	private static TtlPolicy toTtlPolicy(String name, String value, String property) {
		if (isBlank(value)) {
			return TtlPolicy.defaults();
		}
		String normalized = normalizeEnum(value);
		for (RequireTtlMode requireTtl : RequireTtlMode.values()) {
			if (requireTtl.name().equals(normalized)) {
				return TtlPolicy.of(requireTtl, ExistingTtlMode.PRESERVE);
			}
		}
		throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, property,
				"unsupported ttl policy '" + value + "'; expected one of off, warn, reject");
	}

	private static BigKeyPolicy toBigKeyPolicy(String name, String value, String property) {
		if (isBlank(value)) {
			return BigKeyPolicy.defaults();
		}
		String normalized = normalizeEnum(value);
		for (BigKeyMode mode : BigKeyMode.values()) {
			if (mode.name().equals(normalized)) {
				return BigKeyPolicy.builder().mode(mode).build();
			}
		}
		throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, property,
				"unsupported big-key policy '" + value + "'; expected one of off, warn, reject");
	}

	private static TlsSettings toTls(String name, TlsSpec tls, String property) {
		if (tls == null) {
			return TlsSettings.disabled();
		}
		boolean enabled = Boolean.TRUE.equals(tls.getEnabled());
		if (!enabled && tls.getVerifyPeer() != null) {
			throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, property + ".verify-peer",
					"verify-peer only makes sense when TLS is enabled: set " + property + ".enabled: true");
		}
		if (!enabled) {
			return TlsSettings.disabled();
		}
		boolean verifyPeer = (tls.getVerifyPeer() == null) || tls.getVerifyPeer();
		return TlsSettings.of(true, verifyPeer);
	}

	private static PoolSettings toPool(String name, PoolSpec pool, String property) {
		if (pool == null) {
			return PoolSettings.defaults();
		}
		PoolSettings.Builder builder = PoolSettings.builder();
		if (pool.getMaxActive() != null) {
			builder.maxActive(pool.getMaxActive());
		}
		if (pool.getMaxIdle() != null) {
			builder.maxIdle(pool.getMaxIdle());
		}
		if (pool.getMinIdle() != null) {
			builder.minIdle(pool.getMinIdle());
		}
		if (pool.getMaxWait() != null) {
			builder.maxWait(pool.getMaxWait());
		}
		return builder.build();
	}

	private static CapacitySettings toCapacity(String name, CapacitySpec capacity, String property) {
		if (capacity == null) {
			return CapacitySettings.defaults();
		}
		CapacitySettings.Builder builder = CapacitySettings.builder();
		if (capacity.getMaxInFlight() != null) {
			builder.maxInFlight(capacity.getMaxInFlight());
		}
		if (capacity.getMaxWaitingCallers() != null) {
			builder.maxWaitingCallers(capacity.getMaxWaitingCallers());
		}
		if (capacity.getMaxQueuedBytes() != null) {
			builder.maxQueuedBytes(capacity.getMaxQueuedBytes());
		}
		if (capacity.getMaxBlockingConnections() != null) {
			builder.maxBlockingConnections(capacity.getMaxBlockingConnections());
		}
		if (capacity.getMaxPipelineCommands() != null) {
			builder.maxPipelineCommands(capacity.getMaxPipelineCommands());
		}
		if (capacity.getMaxPipelineBytes() != null) {
			builder.maxPipelineBytes(capacity.getMaxPipelineBytes());
		}
		if (capacity.getMaxPipelineConnections() != null) {
			builder.maxPipelineConnections(capacity.getMaxPipelineConnections());
		}
		if (capacity.getPipelineDeadline() != null) {
			builder.pipelineDeadline(capacity.getPipelineDeadline());
		}
		if (capacity.getMaxPubSubMessagesPerListener() != null) {
			builder.maxPubSubMessagesPerListener(capacity.getMaxPubSubMessagesPerListener());
		}
		if (capacity.getMaxPubSubQueuedBytes() != null) {
			builder.maxPubSubQueuedBytes(capacity.getMaxPubSubQueuedBytes());
		}
		if (capacity.getPubSubThreads() != null) {
			builder.pubSubThreads(capacity.getPubSubThreads());
		}
		return builder.build();
	}

	private static ClusterSettings toCluster(String name, ClusterSpec cluster, String property) {
		if (cluster == null) {
			return null;
		}
		ClusterSettings.Builder builder = ClusterSettings.builder();
		if (cluster.getMaxRedirects() != null) {
			builder.maxRedirects(cluster.getMaxRedirects());
		}
		if (cluster.getTopologyRefresh() != null) {
			builder.topologyRefreshPeriod(cluster.getTopologyRefresh());
		}
		if (cluster.getAdaptiveRefreshEnabled() != null) {
			builder.adaptiveRefreshEnabled(cluster.getAdaptiveRefreshEnabled());
		}
		if (!isBlank(cluster.getCrossSlotPolicy())) {
			try {
				builder.crossSlotPolicy(CrossSlotPolicy.fromProperty(cluster.getCrossSlotPolicy()));
			}
			catch (IllegalArgumentException ex) {
				throw invalid(name, EasyRedisErrorCode.CFG_INVALID_VALUE, property + ".cross-slot-policy",
						"unsupported cross-slot policy '" + cluster.getCrossSlotPolicy()
								+ "'; expected one of strict, auto");
			}
		}
		return builder.build();
	}

	private static ScriptingSettings toScripting(ScriptingSpec scripting) {
		if (scripting == null || scripting.getAllowArbitraryEval() == null) {
			return ScriptingSettings.defaults();
		}
		return ScriptingSettings.of(scripting.getAllowArbitraryEval());
	}

	private static MetricsSettings toMetrics(MetricsSpec metrics) {
		if (metrics == null) {
			return MetricsSettings.defaults();
		}
		MetricsSettings.Builder builder = MetricsSettings.builder();
		if (metrics.getEnabled() != null) {
			builder.enabled(metrics.getEnabled());
		}
		if (metrics.getPercentileHistogram() != null) {
			builder.percentileHistogram(metrics.getPercentileHistogram());
		}
		return builder.build();
	}

	private static SlowLogSettings toSlowLog(String name, SlowLogSpec slowLog, String property) {
		if (slowLog == null) {
			return SlowLogSettings.defaults();
		}
		try {
			SlowLogSettings.Builder builder = SlowLogSettings.builder();
			if (slowLog.getEnabled() != null) {
				builder.enabled(slowLog.getEnabled());
			}
			if (slowLog.getThreshold() != null) {
				builder.threshold(slowLog.getThreshold());
			}
			if (slowLog.getSampleRate() != null) {
				builder.sampleRate(slowLog.getSampleRate());
			}
			if (slowLog.getQueueCapacity() != null) {
				builder.queueCapacity(slowLog.getQueueCapacity());
			}
			if (slowLog.getMinIntervalPerCommand() != null) {
				builder.minIntervalPerCommand(slowLog.getMinIntervalPerCommand());
			}
			return builder.build();
		}
		catch (EasyRedisConfigurationException ex) {
			throw new EasyRedisConfigurationException(ex.getErrorCode(), name,
					"invalid slow-log setting at " + property + ": " + ex.getMessage(), ex);
		}
		catch (IllegalArgumentException ex) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, name,
					"invalid slow-log setting at " + property + ": " + ex.getMessage(), ex);
		}
	}

	private static HotKeySettings toHotKey(String name, HotKeySpec hotKey, String property) {
		if (hotKey == null) {
			return HotKeySettings.defaults();
		}
		HotKeySettings.Builder builder = HotKeySettings.builder();
		if (hotKey.getEnabled() != null) {
			builder.enabled(hotKey.getEnabled());
		}
		if (hotKey.getSampleRate() != null) {
			builder.sampleRate(hotKey.getSampleRate());
		}
		if (hotKey.getWindow() != null) {
			builder.window(hotKey.getWindow());
		}
		if (hotKey.getMaxTrackedKeysPerBucket() != null) {
			builder.maxTrackedKeysPerBucket(hotKey.getMaxTrackedKeysPerBucket());
		}
		if (hotKey.getTopN() != null) {
			builder.topN(hotKey.getTopN());
		}
		if (hotKey.getMinSampleCount() != null) {
			builder.minSampleCount(hotKey.getMinSampleCount());
		}
		if (hotKey.getHmacSecret() != null) {
			builder.hmacSecret(hotKey.getHmacSecret().toCharArray());
		}
		try {
			return builder.build();
		}
		catch (IllegalArgumentException ex) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, name,
					"invalid hot-key setting at " + property + ": " + ex.getMessage(), ex);
		}
	}

	private static HealthCheckSettings toHealthCheck(HealthCheckSpec healthCheck) {
		if (healthCheck == null) {
			return HealthCheckSettings.defaults();
		}
		HealthCheckSettings.Builder builder = HealthCheckSettings.builder();
		if (healthCheck.getProbeTimeout() != null) {
			builder.probeTimeout(healthCheck.getProbeTimeout());
		}
		if (healthCheck.getCacheTtl() != null) {
			builder.cacheTtl(healthCheck.getCacheTtl());
		}
		return builder.build();
	}

	private static ShutdownSettings toShutdown(ShutdownSpec shutdown) {
		if (shutdown == null || shutdown.getDrainTimeout() == null) {
			return ShutdownSettings.defaults();
		}
		return ShutdownSettings.builder().drainTimeout(shutdown.getDrainTimeout()).build();
	}

	private static String normalizeEnum(String value) {
		return value.trim().replace('-', '_').toUpperCase(Locale.ROOT);
	}

	private static boolean hasContent(SentinelSpec sentinel) {
		return sentinel != null && (!isBlank(sentinel.getMaster()) || !isEmpty(sentinel.getNodes()));
	}

	private static boolean hasContent(ClusterSpec cluster) {
		return cluster != null && (cluster.getMaxRedirects() != null || cluster.getTopologyRefresh() != null
				|| cluster.getAdaptiveRefreshEnabled() != null || !isBlank(cluster.getCrossSlotPolicy()));
	}

	private static boolean isBlank(String value) {
		return value == null || value.trim().isEmpty();
	}

	private static boolean isEmpty(List<String> values) {
		return values == null || values.isEmpty();
	}

	private static EasyRedisConfigurationException invalid(String name, EasyRedisErrorCode code, String property,
			String detail) {
		return new EasyRedisConfigurationException(code, name, property + " — " + detail);
	}

}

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
package io.github.easyredis.core.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.TtlPolicy;

/**
 * Immutable, validated configuration of one logical Redis instance. Validation happens
 * once in {@link Builder#build() build}, at startup, with error codes — never lazily at
 * runtime. Mode invariants enforced here: Cluster pins database 0; Sentinel requires a
 * monitored master name; replica reads are not offered in standalone mode.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisInstanceConfig {

	private final String name;

	private final RedisMode mode;

	private final List<RedisNodeAddress> nodes;

	private final int database;

	private final Credentials credentials;

	private final ReadPreference readPreference;

	private final Duration connectTimeout;

	private final Duration commandTimeout;

	private final TlsSettings tls;

	private final CapacitySettings capacity;

	private final PoolSettings pool;

	private final ClusterSettings cluster;

	private final SentinelSettings sentinel;

	private final String keyPrefix;

	private final String channelPrefix;

	private final TtlPolicy ttlPolicy;

	private final BigKeyPolicy bigKeyPolicy;

	private final ScriptingSettings scripting;

	private final MetricsSettings metrics;

	private final SlowLogSettings slowLog;

	private final HotKeySettings hotKey;

	private final HealthCheckSettings healthCheck;

	private final ShutdownSettings shutdown;

	private final boolean critical;

	private EasyRedisInstanceConfig(Builder builder) {
		this.name = builder.name;
		this.mode = builder.mode;
		this.nodes = Collections.unmodifiableList(new ArrayList<>(builder.nodes));
		this.database = builder.database;
		this.credentials = builder.credentials;
		this.readPreference = builder.readPreference;
		this.connectTimeout = builder.connectTimeout;
		this.commandTimeout = builder.commandTimeout;
		this.tls = builder.tls;
		this.capacity = builder.capacity;
		this.pool = builder.pool;
		this.cluster = builder.cluster;
		this.sentinel = builder.sentinel;
		this.keyPrefix = builder.keyPrefix;
		this.channelPrefix = builder.channelPrefix;
		this.ttlPolicy = builder.ttlPolicy;
		this.bigKeyPolicy = builder.bigKeyPolicy;
		this.scripting = builder.scripting;
		this.metrics = builder.metrics;
		this.slowLog = builder.slowLog;
		this.hotKey = builder.hotKey;
		this.healthCheck = builder.healthCheck;
		this.shutdown = builder.shutdown;
		this.critical = builder.critical;
	}

	/**
	 * Start a builder for the given instance name and mode.
	 * @param name the logical instance name (see {@link InstanceNames})
	 * @param mode the topology mode
	 * @return a new builder
	 */
	public static Builder builder(String name, RedisMode mode) {
		return new Builder(name, mode);
	}

	/**
	 * Return the logical instance name.
	 * @return the name
	 */
	public String getName() {
		return this.name;
	}

	/**
	 * Return the topology mode.
	 * @return the mode
	 */
	public RedisMode getMode() {
		return this.mode;
	}

	/**
	 * Return the static node addresses (standalone/master-replica nodes, cluster seed
	 * nodes). Empty in sentinel mode, where nodes come from the sentinels.
	 * @return immutable node list
	 */
	public List<RedisNodeAddress> getNodes() {
		return this.nodes;
	}

	/**
	 * Return the logical database index. Always 0 in cluster mode.
	 * @return the database index
	 */
	public int getDatabase() {
		return this.database;
	}

	/**
	 * Return the business credentials for the Redis data nodes.
	 * @return credentials, never {@code null}
	 */
	public Credentials getCredentials() {
		return this.credentials;
	}

	/**
	 * Return the read routing preference.
	 * @return read preference
	 */
	public ReadPreference getReadPreference() {
		return this.readPreference;
	}

	/**
	 * Return the connection establishment timeout.
	 * @return connect timeout
	 */
	public Duration getConnectTimeout() {
		return this.connectTimeout;
	}

	/**
	 * Return the default per-command timeout.
	 * @return command timeout
	 */
	public Duration getCommandTimeout() {
		return this.commandTimeout;
	}

	/**
	 * Return the TLS settings.
	 * @return TLS settings, never {@code null}
	 */
	public TlsSettings getTls() {
		return this.tls;
	}

	/**
	 * Return the admission-control capacities.
	 * @return capacities, never {@code null}
	 */
	public CapacitySettings getCapacity() {
		return this.capacity;
	}

	/**
	 * Return the blocking/exclusive connection pool settings.
	 * @return pool settings, never {@code null}
	 */
	public PoolSettings getPool() {
		return this.pool;
	}

	/**
	 * Return the cluster settings.
	 * @return cluster settings, or {@code null} unless {@link RedisMode#CLUSTER CLUSTER}
	 */
	public ClusterSettings getCluster() {
		return this.cluster;
	}

	/**
	 * Return the sentinel settings.
	 * @return sentinel settings, or {@code null} unless {@link RedisMode#SENTINEL
	 * SENTINEL}
	 */
	public SentinelSettings getSentinel() {
		return this.sentinel;
	}

	/**
	 * Return the static key prefix applied to every logical key. Dynamic (per-tenant)
	 * prefixes come from the {@code KeyPrefixStrategy} SPI, which wins over this static
	 * value when registered.
	 * @return the key prefix, never {@code null}, may be empty
	 */
	public String getKeyPrefix() {
		return this.keyPrefix;
	}

	/**
	 * Return the fixed prefix for pub/sub channels. Channels live in a different
	 * namespace than keys, so this prefix is configured independently.
	 * @return the channel prefix, never {@code null}, may be empty
	 */
	public String getChannelPrefix() {
		return this.channelPrefix;
	}

	/**
	 * Return the TTL enforcement policy applied by the operations layer.
	 * @return the TTL policy, never {@code null}
	 */
	public TtlPolicy getTtlPolicy() {
		return this.ttlPolicy;
	}

	/**
	 * Return the big-key protection policy applied by the operations layer.
	 * @return the big-key policy, never {@code null}
	 */
	public BigKeyPolicy getBigKeyPolicy() {
		return this.bigKeyPolicy;
	}

	/**
	 * Return the metrics settings.
	 * @return the metrics settings, never {@code null}
	 */
	public MetricsSettings getMetrics() {
		return this.metrics;
	}

	/**
	 * Return the slow command log settings.
	 * @return the slow log settings, never {@code null}
	 */
	public SlowLogSettings getSlowLog() {
		return this.slowLog;
	}

	/**
	 * Return the bounded hot-key sampling settings.
	 * @return the hot-key settings, never {@code null}
	 */
	public HotKeySettings getHotKey() {
		return this.hotKey;
	}

	/**
	 * Return the health-check settings.
	 * @return the health-check settings, never {@code null}
	 */
	public HealthCheckSettings getHealthCheck() {
		return this.healthCheck;
	}

	/**
	 * Return the graceful-shutdown settings.
	 * @return the shutdown settings, never {@code null}
	 */
	public ShutdownSettings getShutdown() {
		return this.shutdown;
	}

	/**
	 * Whether this instance is critical for application readiness. When any critical
	 * instance is {@code DOWN} or {@code UNKNOWN} the aggregated readiness reports
	 * {@code DOWN} (503); a {@code DEGRADED} critical instance or failures limited to
	 * non-critical instances only degrade readiness (200). Defaults to {@code true} so a
	 * silently broken Redis surfaces as not-ready unless explicitly opted out.
	 * @return {@code true} if this instance gates readiness
	 */
	public boolean isCritical() {
		return this.critical;
	}

	/**
	 * Return the script execution settings.
	 * @return the scripting settings, never {@code null}
	 */
	public ScriptingSettings getScripting() {
		return this.scripting;
	}

	/**
	 * Builder for {@link EasyRedisInstanceConfig}. All validation is centralized in
	 * {@link #build() build}.
	 */
	public static final class Builder {

		private final String name;

		private final RedisMode mode;

		private List<RedisNodeAddress> nodes = Collections.emptyList();

		private int database;

		private Credentials credentials = Credentials.NONE;

		private ReadPreference readPreference = ReadPreference.MASTER;

		private Duration connectTimeout = Duration.ofSeconds(2);

		private Duration commandTimeout = Duration.ofSeconds(3);

		private TlsSettings tls = TlsSettings.disabled();

		private CapacitySettings capacity = CapacitySettings.defaults();

		private PoolSettings pool = PoolSettings.defaults();

		private ClusterSettings cluster;

		private SentinelSettings sentinel;

		private String keyPrefix = "";

		private String channelPrefix = "";

		private TtlPolicy ttlPolicy = TtlPolicy.defaults();

		private BigKeyPolicy bigKeyPolicy = BigKeyPolicy.defaults();

		private ScriptingSettings scripting = ScriptingSettings.defaults();

		private MetricsSettings metrics = MetricsSettings.defaults();

		private SlowLogSettings slowLog = SlowLogSettings.defaults();

		private HotKeySettings hotKey = HotKeySettings.defaults();

		private HealthCheckSettings healthCheck = HealthCheckSettings.defaults();

		private ShutdownSettings shutdown = ShutdownSettings.defaults();

		private boolean critical = true;

		private Builder(String name, RedisMode mode) {
			this.name = name;
			this.mode = mode;
		}

		/**
		 * Set the static node addresses.
		 * @param nodes node addresses
		 * @return this builder
		 */
		public Builder nodes(List<RedisNodeAddress> nodes) {
			this.nodes = (nodes != null) ? new ArrayList<>(nodes) : Collections.<RedisNodeAddress>emptyList();
			return this;
		}

		/**
		 * Set the logical database index.
		 * @param database 0..15 for non-cluster modes
		 * @return this builder
		 */
		public Builder database(int database) {
			this.database = database;
			return this;
		}

		/**
		 * Set the business credentials.
		 * @param credentials the credentials, {@code null} means none
		 * @return this builder
		 */
		public Builder credentials(Credentials credentials) {
			this.credentials = (credentials != null) ? credentials : Credentials.NONE;
			return this;
		}

		/**
		 * Set the read routing preference.
		 * @param readPreference the preference, {@code null} means master
		 * @return this builder
		 */
		public Builder readPreference(ReadPreference readPreference) {
			this.readPreference = (readPreference != null) ? readPreference : ReadPreference.MASTER;
			return this;
		}

		/**
		 * Set the connection establishment timeout.
		 * @param connectTimeout positive duration
		 * @return this builder
		 */
		public Builder connectTimeout(Duration connectTimeout) {
			this.connectTimeout = connectTimeout;
			return this;
		}

		/**
		 * Set the default per-command timeout.
		 * @param commandTimeout positive duration
		 * @return this builder
		 */
		public Builder commandTimeout(Duration commandTimeout) {
			this.commandTimeout = commandTimeout;
			return this;
		}

		/**
		 * Set the TLS settings.
		 * @param tls TLS settings, {@code null} means disabled
		 * @return this builder
		 */
		public Builder tls(TlsSettings tls) {
			this.tls = (tls != null) ? tls : TlsSettings.disabled();
			return this;
		}

		/**
		 * Set the admission-control capacities.
		 * @param capacity capacities, {@code null} means defaults
		 * @return this builder
		 */
		public Builder capacity(CapacitySettings capacity) {
			this.capacity = (capacity != null) ? capacity : CapacitySettings.defaults();
			return this;
		}

		/**
		 * Set the pool settings.
		 * @param pool pool settings, {@code null} means defaults
		 * @return this builder
		 */
		public Builder pool(PoolSettings pool) {
			this.pool = (pool != null) ? pool : PoolSettings.defaults();
			return this;
		}

		/**
		 * Set the cluster settings (cluster mode only).
		 * @param cluster cluster settings
		 * @return this builder
		 */
		public Builder cluster(ClusterSettings cluster) {
			this.cluster = cluster;
			return this;
		}

		/**
		 * Set the sentinel settings (sentinel mode only).
		 * @param sentinel sentinel settings
		 * @return this builder
		 */
		public Builder sentinel(SentinelSettings sentinel) {
			this.sentinel = sentinel;
			return this;
		}

		/**
		 * Set the static key prefix.
		 * @param keyPrefix the prefix, {@code null} means empty
		 * @return this builder
		 */
		public Builder keyPrefix(String keyPrefix) {
			this.keyPrefix = (keyPrefix != null) ? keyPrefix : "";
			return this;
		}

		/**
		 * Set the pub/sub channel prefix (independent from the key prefix).
		 * @param channelPrefix the prefix, {@code null} means empty
		 * @return this builder
		 */
		public Builder channelPrefix(String channelPrefix) {
			this.channelPrefix = (channelPrefix != null) ? channelPrefix : "";
			return this;
		}

		/**
		 * Set the TTL enforcement policy.
		 * @param ttlPolicy the policy, {@code null} means defaults
		 * @return this builder
		 */
		public Builder ttlPolicy(TtlPolicy ttlPolicy) {
			this.ttlPolicy = (ttlPolicy != null) ? ttlPolicy : TtlPolicy.defaults();
			return this;
		}

		/**
		 * Set the big-key protection policy.
		 * @param bigKeyPolicy the policy, {@code null} means defaults
		 * @return this builder
		 */
		public Builder bigKeyPolicy(BigKeyPolicy bigKeyPolicy) {
			this.bigKeyPolicy = (bigKeyPolicy != null) ? bigKeyPolicy : BigKeyPolicy.defaults();
			return this;
		}

		/**
		 * Set the script execution settings.
		 * @param scripting the settings, {@code null} means defaults (arbitrary
		 * {@code EVAL} disabled)
		 * @return this builder
		 */
		public Builder scripting(ScriptingSettings scripting) {
			this.scripting = (scripting != null) ? scripting : ScriptingSettings.defaults();
			return this;
		}

		/**
		 * Set the metrics settings.
		 * @param metrics the settings, {@code null} means defaults
		 * @return this builder
		 */
		public Builder metrics(MetricsSettings metrics) {
			this.metrics = (metrics != null) ? metrics : MetricsSettings.defaults();
			return this;
		}

		/**
		 * Set the slow command log settings.
		 * @param slowLog the settings, {@code null} means defaults
		 * @return this builder
		 */
		public Builder slowLog(SlowLogSettings slowLog) {
			this.slowLog = (slowLog != null) ? slowLog : SlowLogSettings.defaults();
			return this;
		}

		/**
		 * Set the bounded hot-key sampler.
		 * @param hotKey the settings, {@code null} means defaults (disabled)
		 * @return this builder
		 */
		public Builder hotKey(HotKeySettings hotKey) {
			this.hotKey = (hotKey != null) ? hotKey : HotKeySettings.defaults();
			return this;
		}

		/**
		 * Set the health-check settings.
		 * @param healthCheck the settings, {@code null} means defaults
		 * @return this builder
		 */
		public Builder healthCheck(HealthCheckSettings healthCheck) {
			this.healthCheck = (healthCheck != null) ? healthCheck : HealthCheckSettings.defaults();
			return this;
		}

		/**
		 * Set the graceful-shutdown settings.
		 * @param shutdown the settings, {@code null} means defaults
		 * @return this builder
		 */
		public Builder shutdown(ShutdownSettings shutdown) {
			this.shutdown = (shutdown != null) ? shutdown : ShutdownSettings.defaults();
			return this;
		}

		/**
		 * Mark whether this instance gates application readiness. Defaults to
		 * {@code true}; set {@code false} for auxiliary instances (for example a pure
		 * cache tier) whose outage must not fail readiness.
		 * @param critical {@code true} if readiness depends on this instance
		 * @return this builder
		 */
		public Builder critical(boolean critical) {
			this.critical = critical;
			return this;
		}

		/**
		 * Build and validate the configuration. All mode invariants are checked here,
		 * once, at startup.
		 * @return validated immutable configuration
		 */
		public EasyRedisInstanceConfig build() {
			InstanceNames.validateAllowingDefault(this.name);
			if (this.mode == null) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
						"mode is required for instance '" + this.name + "'");
			}
			validateTimeouts();
			validateDatabase();
			validateModeSpecific();
			validateReadPreference();
			return new EasyRedisInstanceConfig(this);
		}

		private void validateTimeouts() {
			if (isNotPositive(this.connectTimeout)) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"connect-timeout must be positive for instance '" + this.name + "'");
			}
			if (isNotPositive(this.commandTimeout)) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_TIMEOUT,
						"command-timeout must be positive for instance '" + this.name + "'");
			}
		}

		private void validateDatabase() {
			if (this.mode == RedisMode.CLUSTER) {
				if (this.database != 0) {
					throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_CLUSTER_DATABASE,
							"cluster mode only supports database 0, got " + this.database + " for instance '"
									+ this.name + "'");
				}
			}
			else if (this.database < 0 || this.database > 15) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
						"database must be between 0 and 15 for instance '" + this.name + "', got " + this.database);
			}
		}

		private void validateModeSpecific() {
			if (this.mode == RedisMode.SENTINEL) {
				if (this.sentinel == null) {
					throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_SENTINEL_MASTER_REQUIRED,
							"sentinel settings (master and nodes) are required for sentinel instance '" + this.name
									+ "'");
				}
			}
			else if (this.nodes.isEmpty()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_NO_NODES,
						"at least one node address is required for " + this.mode.propertyId() + " instance '"
								+ this.name + "' — easy-redis never assumes localhost");
			}
			if (this.mode == RedisMode.CLUSTER && this.cluster == null) {
				this.cluster = ClusterSettings.defaults();
			}
		}

		private void validateReadPreference() {
			if (this.mode == RedisMode.STANDALONE && this.readPreference != ReadPreference.MASTER) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_READ_PREFERENCE_UNSUPPORTED,
						"read-from-replica is not meaningful in standalone mode (instance '" + this.name
								+ "'); use master-replica, sentinel or cluster mode");
			}
		}

		private static boolean isNotPositive(Duration duration) {
			return duration == null || duration.isNegative() || duration.isZero();
		}

	}

}

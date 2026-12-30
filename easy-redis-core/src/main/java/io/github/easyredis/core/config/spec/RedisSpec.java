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
import java.util.List;

/**
 * Mutable binding DTO for one logical Redis instance's external properties. This is
 * <em>not</em> the runtime model: the Boot2/Boot3 auto-configuration modules bind the
 * configuration tree into this plain JavaBean shape with the Spring {@code Binder} (no
 * annotations required), and {@link SpecConverter} then turns it into the immutable,
 * validated {@link io.github.easyredis.core.config.EasyRedisInstanceConfig}.
 *
 * <p>
 * Every field is a boxed type or {@link String} so that "not configured" ({@code null})
 * is distinguishable from an explicit value. No default is ever hard-coded in this DTO:
 * {@code null} falls back to the owning {@code *Settings.defaults()} during conversion.
 * String-typed enums ({@code mode}, {@code readPreference}, {@code ttlPolicy},
 * {@code bigKeyPolicy}) keep the binder side annotation-free and are validated in one
 * place by the converter.
 *
 * @author Easy Redis contributors
 */
public class RedisSpec {

	/**
	 * Master switch consulted by the Boot layer ({@code easy.redis.enabled}); ignored by
	 * the core conversion. {@code null} means "no override".
	 */
	private Boolean enabled;

	/**
	 * Whether the Boot layer warns when {@code spring-boot-starter-data-redis} coexists
	 * ({@code easy.redis.legacy-warn}); ignored by the core conversion.
	 */
	private Boolean legacyWarn;

	/**
	 * Deployment mode id: {@code standalone}, {@code master-replica}, {@code sentinel} or
	 * {@code cluster} (case-insensitive). {@code null} means standalone.
	 */
	private String mode;

	/**
	 * Logical database index; must be 0 in cluster mode.
	 */
	private Integer database;

	/**
	 * Node addresses in {@code host:port} form (IPv6 may use {@code [host]:port}). Empty
	 * in sentinel mode, where sentinel nodes are configured instead.
	 */
	private List<String> nodes;

	/**
	 * ACL user name; requires {@link #password password} to be set.
	 */
	private String username;

	/**
	 * ACL password for the data nodes. Never logged.
	 */
	private String password;

	/**
	 * Password for the Sentinel nodes themselves (sentinel mode only); never the business
	 * credentials.
	 */
	private String sentinelPassword;

	/**
	 * Read routing: {@code master}, {@code replica} or {@code prefer-replica}
	 * (case-insensitive). Replica reads are rejected in standalone mode.
	 */
	private String readPreference;

	/**
	 * Connection establishment timeout; bound natively by the Boot {@code Binder}.
	 */
	private Duration connectTimeout;

	/**
	 * Per-command timeout; bound natively by the Boot {@code Binder}.
	 */
	private Duration commandTimeout;

	/**
	 * Global key prefix applied by the key codec; empty means none.
	 */
	private String keyPrefix;

	/**
	 * Global pub/sub channel prefix; empty means none.
	 */
	private String channelPrefix;

	/**
	 * Require-TTL policy for writes without TTL: {@code off}, {@code warn} or
	 * {@code reject} (case-insensitive).
	 */
	private String ttlPolicy;

	/**
	 * Big-key guard reaction mode: {@code off}, {@code warn} or {@code reject}
	 * (case-insensitive).
	 */
	private String bigKeyPolicy;

	/**
	 * TLS settings.
	 */
	private TlsSpec tls;

	/**
	 * Dedicated blocking/exclusive connection pool settings.
	 */
	private PoolSpec pool;

	/**
	 * Admission-control capacities.
	 */
	private CapacitySpec capacity;

	/**
	 * Cluster-mode settings; only valid when {@code mode=cluster}.
	 */
	private ClusterSpec cluster;

	/**
	 * Sentinel-mode settings; required when {@code mode=sentinel}, rejected otherwise.
	 */
	private SentinelSpec sentinel;

	/**
	 * Script execution settings.
	 */
	private ScriptingSpec scripting;

	/**
	 * Metrics settings.
	 */
	private MetricsSpec metrics;

	/**
	 * Slow command log settings.
	 */
	private SlowLogSpec slowLog;

	/**
	 * Bounded hot-key sampling settings.
	 */
	private HotKeySpec hotKey;

	/**
	 * Health-check tuning.
	 */
	private HealthCheckSpec healthCheck;

	/**
	 * Graceful-shutdown tuning.
	 */
	private ShutdownSpec shutdown;

	/**
	 * Whether this instance gates application readiness. When {@code true} (the default)
	 * a {@code DOWN} or {@code UNKNOWN} probe of this instance fails the aggregated
	 * readiness ({@code easyRedis} health indicator reports DOWN → 503); {@code DEGRADED}
	 * or failures of non-critical instances only degrade readiness (200). Set
	 * {@code false} for auxiliary instances whose outage must not fail readiness.
	 */
	private Boolean critical;

	/**
	 * @return the enabled override, or {@code null} for "no override"
	 */
	public Boolean getEnabled() {
		return this.enabled;
	}

	/**
	 * @param enabled the enabled override
	 */
	public void setEnabled(Boolean enabled) {
		this.enabled = enabled;
	}

	/**
	 * @return the legacy-coexistence warning flag, or {@code null}
	 */
	public Boolean getLegacyWarn() {
		return this.legacyWarn;
	}

	/**
	 * @param legacyWarn the legacy-coexistence warning flag
	 */
	public void setLegacyWarn(Boolean legacyWarn) {
		this.legacyWarn = legacyWarn;
	}

	/**
	 * @return the deployment mode id, or {@code null} for standalone
	 */
	public String getMode() {
		return this.mode;
	}

	/**
	 * @param mode the deployment mode id
	 */
	public void setMode(String mode) {
		this.mode = mode;
	}

	/**
	 * @return the logical database index, or {@code null} for 0
	 */
	public Integer getDatabase() {
		return this.database;
	}

	/**
	 * @param database the logical database index
	 */
	public void setDatabase(Integer database) {
		this.database = database;
	}

	/**
	 * @return the node addresses in {@code host:port} form, or {@code null}
	 */
	public List<String> getNodes() {
		return this.nodes;
	}

	/**
	 * @param nodes the node addresses
	 */
	public void setNodes(List<String> nodes) {
		this.nodes = nodes;
	}

	/**
	 * @return the ACL user name, or {@code null}
	 */
	public String getUsername() {
		return this.username;
	}

	/**
	 * @param username the ACL user name
	 */
	public void setUsername(String username) {
		this.username = username;
	}

	/**
	 * @return the ACL password, or {@code null}
	 */
	public String getPassword() {
		return this.password;
	}

	/**
	 * @param password the ACL password
	 */
	public void setPassword(String password) {
		this.password = password;
	}

	/**
	 * @return the Sentinel-node password, or {@code null}
	 */
	public String getSentinelPassword() {
		return this.sentinelPassword;
	}

	/**
	 * @param sentinelPassword the Sentinel-node password
	 */
	public void setSentinelPassword(String sentinelPassword) {
		this.sentinelPassword = sentinelPassword;
	}

	/**
	 * @return the read preference id, or {@code null} for master
	 */
	public String getReadPreference() {
		return this.readPreference;
	}

	/**
	 * @param readPreference the read preference id
	 */
	public void setReadPreference(String readPreference) {
		this.readPreference = readPreference;
	}

	/**
	 * @return the connect timeout, or {@code null} for the default
	 */
	public Duration getConnectTimeout() {
		return this.connectTimeout;
	}

	/**
	 * @param connectTimeout the connect timeout
	 */
	public void setConnectTimeout(Duration connectTimeout) {
		this.connectTimeout = connectTimeout;
	}

	/**
	 * @return the command timeout, or {@code null} for the default
	 */
	public Duration getCommandTimeout() {
		return this.commandTimeout;
	}

	/**
	 * @param commandTimeout the command timeout
	 */
	public void setCommandTimeout(Duration commandTimeout) {
		this.commandTimeout = commandTimeout;
	}

	/**
	 * @return the global key prefix, or {@code null} for none
	 */
	public String getKeyPrefix() {
		return this.keyPrefix;
	}

	/**
	 * @param keyPrefix the global key prefix
	 */
	public void setKeyPrefix(String keyPrefix) {
		this.keyPrefix = keyPrefix;
	}

	/**
	 * @return the global channel prefix, or {@code null} for none
	 */
	public String getChannelPrefix() {
		return this.channelPrefix;
	}

	/**
	 * @param channelPrefix the global channel prefix
	 */
	public void setChannelPrefix(String channelPrefix) {
		this.channelPrefix = channelPrefix;
	}

	/**
	 * @return the require-TTL policy id, or {@code null} for off
	 */
	public String getTtlPolicy() {
		return this.ttlPolicy;
	}

	/**
	 * @param ttlPolicy the require-TTL policy id
	 */
	public void setTtlPolicy(String ttlPolicy) {
		this.ttlPolicy = ttlPolicy;
	}

	/**
	 * @return the big-key reaction mode id, or {@code null} for warn
	 */
	public String getBigKeyPolicy() {
		return this.bigKeyPolicy;
	}

	/**
	 * @param bigKeyPolicy the big-key reaction mode id
	 */
	public void setBigKeyPolicy(String bigKeyPolicy) {
		this.bigKeyPolicy = bigKeyPolicy;
	}

	/**
	 * @return the TLS settings, or {@code null}
	 */
	public TlsSpec getTls() {
		return this.tls;
	}

	/**
	 * @param tls the TLS settings
	 */
	public void setTls(TlsSpec tls) {
		this.tls = tls;
	}

	/**
	 * @return the pool settings, or {@code null}
	 */
	public PoolSpec getPool() {
		return this.pool;
	}

	/**
	 * @param pool the pool settings
	 */
	public void setPool(PoolSpec pool) {
		this.pool = pool;
	}

	/**
	 * @return the capacity settings, or {@code null}
	 */
	public CapacitySpec getCapacity() {
		return this.capacity;
	}

	/**
	 * @param capacity the capacity settings
	 */
	public void setCapacity(CapacitySpec capacity) {
		this.capacity = capacity;
	}

	/**
	 * @return the cluster settings, or {@code null}
	 */
	public ClusterSpec getCluster() {
		return this.cluster;
	}

	/**
	 * @param cluster the cluster settings
	 */
	public void setCluster(ClusterSpec cluster) {
		this.cluster = cluster;
	}

	/**
	 * @return the sentinel settings, or {@code null}
	 */
	public SentinelSpec getSentinel() {
		return this.sentinel;
	}

	/**
	 * @param sentinel the sentinel settings
	 */
	public void setSentinel(SentinelSpec sentinel) {
		this.sentinel = sentinel;
	}

	/**
	 * @return the scripting settings, or {@code null}
	 */
	public ScriptingSpec getScripting() {
		return this.scripting;
	}

	/**
	 * @param scripting the scripting settings
	 */
	public void setScripting(ScriptingSpec scripting) {
		this.scripting = scripting;
	}

	/**
	 * @return the metrics settings, or {@code null}
	 */
	public MetricsSpec getMetrics() {
		return this.metrics;
	}

	/**
	 * @param metrics the metrics settings
	 */
	public void setMetrics(MetricsSpec metrics) {
		this.metrics = metrics;
	}

	/**
	 * @return the slow log settings, or {@code null}
	 */
	public SlowLogSpec getSlowLog() {
		return this.slowLog;
	}

	/**
	 * @param slowLog the slow log settings
	 */
	public void setSlowLog(SlowLogSpec slowLog) {
		this.slowLog = slowLog;
	}

	/**
	 * @return bounded hot-key sampling settings
	 */
	public HotKeySpec getHotKey() {
		return this.hotKey;
	}

	/**
	 * @param hotKey bounded hot-key sampling settings
	 */
	public void setHotKey(HotKeySpec hotKey) {
		this.hotKey = hotKey;
	}

	/**
	 * @return the health-check settings, or {@code null}
	 */
	public HealthCheckSpec getHealthCheck() {
		return this.healthCheck;
	}

	/**
	 * @param healthCheck the health-check settings
	 */
	public void setHealthCheck(HealthCheckSpec healthCheck) {
		this.healthCheck = healthCheck;
	}

	/**
	 * @return the shutdown settings, or {@code null}
	 */
	public ShutdownSpec getShutdown() {
		return this.shutdown;
	}

	/**
	 * @param shutdown the shutdown settings
	 */
	public void setShutdown(ShutdownSpec shutdown) {
		this.shutdown = shutdown;
	}

	/**
	 * @return whether this instance gates readiness, or {@code null} for the default
	 * ({@code true})
	 */
	public Boolean getCritical() {
		return this.critical;
	}

	/**
	 * @param critical whether this instance gates readiness
	 */
	public void setCritical(Boolean critical) {
		this.critical = critical;
	}

}

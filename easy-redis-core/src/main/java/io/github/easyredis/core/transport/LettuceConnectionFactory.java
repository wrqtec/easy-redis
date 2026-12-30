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
package io.github.easyredis.core.transport;

import java.time.Duration;
import java.util.List;

import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.ReadFrom;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.cluster.ClusterClientOptions;
import io.lettuce.core.cluster.ClusterTopologyRefreshOptions;
import io.lettuce.core.cluster.RedisClusterClient;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.masterreplica.MasterReplica;
import io.lettuce.core.masterreplica.StatefulRedisMasterReplicaConnection;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.ReadPreference;
import io.github.easyredis.core.config.RedisMode;

/**
 * Lettuce-backed {@link EasyRedisConnectionFactory} covering all four topology modes. One
 * multiplexed master connection and one read-preference connection per factory;
 * {@code REJECT_COMMANDS} disconnected behavior so commands fail fast during outages
 * instead of queueing unboundedly. Cluster redirects and topology refresh follow
 * {@link io.github.easyredis.core.config.ClusterSettings}.
 *
 * @author Easy Redis contributors
 */
public final class LettuceConnectionFactory implements EasyRedisConnectionFactory {

	private final EasyRedisInstanceConfig config;

	private final EasyRedisClientResources clientResources;

	private final SharedClientResources.Lease resourcesLease;

	private final AbstractRedisClient client;

	private final List<RedisURI> dataUris;

	private final RedisURI sentinelUri;

	private StatefulConnection<byte[], byte[]> masterConnection;

	private StatefulConnection<byte[], byte[]> readConnection;

	private StatefulRedisPubSubConnection<byte[], byte[]> pubSubConnection;

	private BlockingCommandPool blockingCommandPool;

	private BlockingCommandPool pipelinePool;

	private MasterPinnedTransactionPool transactionPool;

	private boolean closed;

	/**
	 * Create a factory. Never connects to Redis.
	 * @param config the validated instance configuration
	 * @param clientResources the shared or dedicated resources holder; this factory
	 * acquires one reference and releases it on {@link #close() close}
	 */
	public LettuceConnectionFactory(EasyRedisInstanceConfig config, EasyRedisClientResources clientResources) {
		this.config = config;
		this.clientResources = clientResources;
		this.resourcesLease = null;
		this.dataUris = (config.getMode() != RedisMode.SENTINEL) ? RedisUris.dataUris(config) : null;
		this.sentinelUri = (config.getMode() == RedisMode.SENTINEL) ? RedisUris.sentinelUri(config) : null;
		this.client = createClient(clientResources.acquire());
	}

	/**
	 * Create a factory from an already-acquired shared resource lease.
	 * @param config the validated instance configuration
	 * @param resourcesLease lease pinned before a possible concurrent resource rebuild
	 */
	public LettuceConnectionFactory(EasyRedisInstanceConfig config, SharedClientResources.Lease resourcesLease) {
		this.config = config;
		this.clientResources = resourcesLease.getResources();
		this.resourcesLease = resourcesLease;
		this.dataUris = (config.getMode() != RedisMode.SENTINEL) ? RedisUris.dataUris(config) : null;
		this.sentinelUri = (config.getMode() == RedisMode.SENTINEL) ? RedisUris.sentinelUri(config) : null;
		this.client = createClient(resourcesLease.getDelegate());
	}

	private AbstractRedisClient createClient(io.lettuce.core.resource.ClientResources resources) {
		try {
			ClientOptions base = baseOptions(this.config);
			switch (this.config.getMode()) {
				case CLUSTER:
					RedisClusterClient clusterClient = RedisClusterClient.create(resources, this.dataUris);
					ClusterTopologyRefreshOptions.Builder topology = ClusterTopologyRefreshOptions.builder()
						.enablePeriodicRefresh(this.config.getCluster().getTopologyRefreshPeriod());
					if (this.config.getCluster().isAdaptiveRefreshEnabled()) {
						topology.enableAdaptiveRefreshTrigger(
								ClusterTopologyRefreshOptions.RefreshTrigger.MOVED_REDIRECT,
								ClusterTopologyRefreshOptions.RefreshTrigger.ASK_REDIRECT,
								ClusterTopologyRefreshOptions.RefreshTrigger.PERSISTENT_RECONNECTS);
					}
					clusterClient.setOptions(ClusterClientOptions.builder(base)
						.topologyRefreshOptions(topology.build())
						.maxRedirects(this.config.getCluster().getMaxRedirects())
						// CLUSTER NODES may expose an IP while ASK/MOVED advertises the
						// node's configured hostname. Both identify the same Redis node.
						.validateClusterNodeMembership(false)
						.build());
					return clusterClient;
				case SENTINEL: {
					RedisClient redisClient = RedisClient.create(resources, this.sentinelUri);
					redisClient.setOptions(base);
					return redisClient;
				}
				default: {
					// STANDALONE and MASTER_REPLICA share a plain client; master-replica
					// connections are established via MasterReplica with role discovery.
					// The
					// client is bound to the first data node so that pub/sub connections
					// have
					// a RedisURI to derive their target from.
					RedisClient redisClient = RedisClient.create(resources, this.dataUris.get(0));
					redisClient.setOptions(base);
					return redisClient;
				}
			}
		}
		catch (RuntimeException | Error ex) {
			releaseResources();
			throw ex;
		}
	}

	private void releaseResources() {
		if (this.resourcesLease != null) {
			this.resourcesLease.close();
		}
		else {
			this.clientResources.release();
		}
	}

	/**
	 * Build the base {@link ClientOptions}: fast-fail disconnected behavior plus an
	 * independent connect timeout (command timeouts live on the client default timeout
	 * and per-{@link RedisURI} timeout). Visible for testing.
	 * @param config the instance configuration
	 * @return base client options
	 */
	static ClientOptions baseOptions(EasyRedisInstanceConfig config) {
		return ClientOptions.builder()
			.socketOptions(io.lettuce.core.SocketOptions.builder().connectTimeout(config.getConnectTimeout()).build())
			.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
			.timeoutOptions(TimeoutOptions.builder()
				.timeoutSource(new SyncCommandTimeoutSource(config.getCommandTimeout()))
				.build())
			.build();
	}

	static void updateCommandTimeout(RedisClient client, Duration timeout) {
		client.setOptions(client.getOptions()
			.mutate()
			.timeoutOptions(TimeoutOptions.builder().timeoutSource(new SyncCommandTimeoutSource(timeout)).build())
			.build());
	}

	static void updateCommandTimeout(RedisClusterClient client, Duration timeout) {
		client.setOptions(ClusterClientOptions.builder(client.getOptions())
			.timeoutOptions(TimeoutOptions.builder().timeoutSource(new SyncCommandTimeoutSource(timeout)).build())
			.build());
	}

	/**
	 * Expose the underlying client for wiring assertions in tests.
	 * @return the Lettuce client
	 */
	AbstractRedisClient getClient() {
		return this.client;
	}

	@Override
	public String getInstanceName() {
		return this.config.getName();
	}

	@Override
	public RedisMode getMode() {
		return this.config.getMode();
	}

	@Override
	public synchronized StatefulConnection<byte[], byte[]> getConnection() {
		checkOpen();
		if (this.masterConnection == null) {
			this.masterConnection = connect(ReadFrom.MASTER);
		}
		return this.masterConnection;
	}

	@Override
	public synchronized StatefulConnection<byte[], byte[]> getReadConnection() {
		checkOpen();
		if (this.config.getMode() == RedisMode.STANDALONE) {
			// standalone has no replicas; configuration already pins MASTER
			return getConnection();
		}
		if (this.readConnection == null) {
			this.readConnection = connect(toReadFrom(this.config.getReadPreference()));
		}
		return this.readConnection;
	}

	@Override
	public synchronized StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
		checkOpen();
		if (this.pubSubConnection == null) {
			this.pubSubConnection = (this.config.getMode() == RedisMode.CLUSTER)
					? ((RedisClusterClient) this.client).connectPubSub(ByteArrayCodec.INSTANCE)
					: ((RedisClient) this.client).connectPubSub(ByteArrayCodec.INSTANCE);
		}
		return this.pubSubConnection;
	}

	@Override
	public synchronized BlockingCommandPool getBlockingCommandPool() {
		checkOpen();
		if (this.blockingCommandPool == null) {
			this.blockingCommandPool = new BlockingCommandPool(() -> connect(ReadFrom.MASTER),
					this.config.getCapacity().getMaxBlockingConnections(), this.config.getName());
		}
		return this.blockingCommandPool;
	}

	@Override
	public synchronized BlockingCommandPool getPipelinePool() {
		checkOpen();
		if (this.pipelinePool == null) {
			this.pipelinePool = new BlockingCommandPool(() -> connect(ReadFrom.MASTER),
					this.config.getCapacity().getMaxPipelineConnections(), this.config.getName());
		}
		return this.pipelinePool;
	}

	@Override
	public synchronized EasyRedisConnectionFactory.TransactionConnection acquireTransactionConnection(Duration maxWait,
			Integer slot) {
		checkOpen();
		if (this.transactionPool == null) {
			this.transactionPool = new MasterPinnedTransactionPool(this.config, this.client.getResources(),
					this::getConnection);
		}
		return this.transactionPool.acquire(maxWait, slot);
	}

	private StatefulConnection<byte[], byte[]> connect(ReadFrom readFrom) {
		switch (this.config.getMode()) {
			case CLUSTER:
				return prepareClusterConnection(((RedisClusterClient) this.client).connect(ByteArrayCodec.INSTANCE),
						readFrom, this.config.getCommandTimeout(), this.config.getName());
			case SENTINEL: {
				StatefulRedisMasterReplicaConnection<byte[], byte[]> connection = MasterReplica
					.connect((RedisClient) this.client, ByteArrayCodec.INSTANCE, this.sentinelUri);
				connection.setReadFrom(readFrom);
				return connection;
			}
			case MASTER_REPLICA: {
				StatefulRedisMasterReplicaConnection<byte[], byte[]> connection = MasterReplica
					.connect((RedisClient) this.client, ByteArrayCodec.INSTANCE, this.dataUris);
				connection.setReadFrom(readFrom);
				return connection;
			}
			default:
				return ((RedisClient) this.client).connect(ByteArrayCodec.INSTANCE, this.dataUris.get(0));
		}
	}

	static StatefulRedisClusterConnection<byte[], byte[]> prepareClusterConnection(
			StatefulRedisClusterConnection<byte[], byte[]> connection, ReadFrom readFrom, Duration commandTimeout,
			String instanceName) {
		try {
			connection.setReadFrom(readFrom);
			// The host/port overload completes shared physical connections without
			// installing slot-writer/read-cache entries. Lettuce remains the sole owner
			// of those caches and their synchronization.
			ClusterConnectionReadiness.awaitReady(connection.getPartitions(), readFrom, null, commandTimeout,
					instanceName, connection::getConnectionAsync,
					predicate -> connection.async().readonly(predicate).commands().ping());
			return connection;
		}
		catch (RuntimeException | Error ex) {
			closeQuietly(connection);
			throw ex;
		}
	}

	private static ReadFrom toReadFrom(ReadPreference preference) {
		switch (preference) {
			case REPLICA:
				return ReadFrom.REPLICA;
			case PREFER_REPLICA:
				return ReadFrom.REPLICA_PREFERRED;
			default:
				return ReadFrom.MASTER;
		}
	}

	@Override
	public void validate() {
		StatefulConnection<byte[], byte[]> connection = getConnection();
		if (connection instanceof StatefulRedisClusterConnection) {
			((StatefulRedisClusterConnection<byte[], byte[]>) connection).sync().ping();
		}
		else {
			((io.lettuce.core.api.StatefulRedisConnection<byte[], byte[]>) connection).sync().ping();
		}
	}

	private void checkOpen() {
		if (this.closed) {
			throw new IllegalStateException(
					"Connection factory for instance '" + this.config.getName() + "' is closed");
		}
	}

	/**
	 * Apply a command-timeout-only runtime update without replacing any connection.
	 * @param timeout validated command timeout
	 */
	public synchronized void updateCommandTimeout(Duration timeout) {
		checkOpen();
		if (this.client instanceof RedisClusterClient) {
			updateCommandTimeout((RedisClusterClient) this.client, timeout);
		}
		else {
			updateCommandTimeout((RedisClient) this.client, timeout);
		}
		if (this.transactionPool != null) {
			this.transactionPool.updateCommandTimeout(timeout);
		}
	}

	@Override
	public synchronized void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		closeQuietly(this.masterConnection);
		closeQuietly(this.readConnection);
		closeQuietly(this.pubSubConnection);
		if (this.blockingCommandPool != null) {
			this.blockingCommandPool.close();
		}
		if (this.pipelinePool != null) {
			this.pipelinePool.close();
		}
		if (this.transactionPool != null) {
			this.transactionPool.close();
		}
		try {
			this.client.shutdown();
		}
		finally {
			releaseResources();
		}
	}

	private static void closeQuietly(StatefulConnection<byte[], byte[]> connection) {
		if (connection != null) {
			try {
				connection.close();
			}
			catch (RuntimeException ex) {
				// closing must never fail the caller; the socket is dead anyway
			}
		}
	}

}

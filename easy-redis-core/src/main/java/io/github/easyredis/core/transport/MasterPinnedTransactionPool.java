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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.cluster.models.partitions.Partitions;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.sentinel.api.StatefulRedisSentinelConnection;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.exception.BackpressureTimeoutException;

/**
 * Bounded pool of direct master connections for MULTI/EXEC. A routing connection is used
 * only for topology discovery; it is never used for transaction commands. Each target has
 * its own Lettuce client and blocking pool, while one semaphore bounds the total number
 * of borrowed connections across all targets.
 */
final class MasterPinnedTransactionPool implements AutoCloseable {

	private final EasyRedisInstanceConfig config;

	private final ClientResources resources;

	private final Supplier<StatefulConnection<byte[], byte[]>> topologyConnection;

	private final Semaphore permits;

	private final Map<Target, BlockingCommandPool> pools = new ConcurrentHashMap<>();

	private final Map<Target, RedisClient> clients = new ConcurrentHashMap<>();

	private volatile boolean closed;

	private volatile RedisClient sentinelClient;

	MasterPinnedTransactionPool(EasyRedisInstanceConfig config, ClientResources resources,
			Supplier<StatefulConnection<byte[], byte[]>> topologyConnection) {
		this.config = config;
		this.resources = resources;
		this.topologyConnection = topologyConnection;
		this.permits = new Semaphore(config.getCapacity().getMaxBlockingConnections());
	}

	EasyRedisConnectionFactory.TransactionConnection acquire(Duration maxWait, Integer slot) {
		if (this.closed) {
			throw new RedisConnectionException(
					"Transaction pool for instance '" + this.config.getName() + "' is closed");
		}
		boolean acquired;
		try {
			acquired = this.permits.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new BackpressureTimeoutException(this.config.getName(),
					"interrupted while waiting for a transaction connection", ex);
		}
		if (!acquired) {
			throw new BackpressureTimeoutException(this.config.getName(),
					"timed out waiting for a transaction connection");
		}
		BlockingCommandPool.PooledConnection pooled = null;
		try {
			Target target = discover(slot);
			BlockingCommandPool pool = this.pools.computeIfAbsent(target, this::createPool);
			pooled = pool.acquire(Duration.ZERO);
			validateMaster(pooled.connection());
			BlockingCommandPool.PooledConnection borrowed = pooled;
			return new EasyRedisConnectionFactory.TransactionConnection() {
				private boolean released;

				@Override
				public StatefulConnection<byte[], byte[]> connection() {
					return borrowed.connection();
				}

				@Override
				public synchronized void release(boolean reusable) {
					if (this.released) {
						return;
					}
					this.released = true;
					try {
						borrowed.release(reusable && !MasterPinnedTransactionPool.this.closed);
					}
					finally {
						MasterPinnedTransactionPool.this.permits.release();
					}
				}
			};
		}
		catch (RuntimeException | Error ex) {
			if (pooled != null) {
				pooled.release(false);
			}
			this.permits.release();
			throw ex;
		}
	}

	private BlockingCommandPool createPool(Target target) {
		RedisClient client = this.clients.computeIfAbsent(target, this::createClient);
		return new BlockingCommandPool(() -> client.connect(ByteArrayCodec.INSTANCE),
				this.config.getCapacity().getMaxBlockingConnections(), this.config.getName() + "-transaction");
	}

	private RedisClient createClient(Target target) {
		RedisURI uri = RedisUris.directUri(this.config, target.host, target.port);
		RedisClient client = RedisClient.create(this.resources, uri);
		client.setOptions(LettuceConnectionFactory.baseOptions(this.config));
		client.setDefaultTimeout(this.config.getCommandTimeout());
		return client;
	}

	private Target discover(Integer slot) {
		switch (this.config.getMode()) {
			case STANDALONE:
				RedisNodeAddress node = this.config.getNodes().get(0);
				return new Target(node.getHost(), node.getPort());
			case SENTINEL:
				return discoverSentinelMaster();
			case MASTER_REPLICA:
				return discoverMasterReplica();
			case CLUSTER:
				return discoverClusterMaster(slot);
			default:
				throw new IllegalStateException("Unsupported Redis mode " + this.config.getMode());
		}
	}

	private Target discoverSentinelMaster() {
		StatefulRedisSentinelConnection<String, String> connection = null;
		try {
			connection = sentinelClient().connectSentinel();
			java.net.SocketAddress address = connection.sync()
				.getMasterAddrByName(this.config.getSentinel().getMasterId());
			if (address instanceof java.net.InetSocketAddress) {
				java.net.InetSocketAddress inet = (java.net.InetSocketAddress) address;
				return new Target(inet.getHostString(), inet.getPort());
			}
			throw new RedisConnectionException(
					"Sentinel returned no master for " + this.config.getSentinel().getMasterId());
		}
		finally {
			if (connection != null) {
				connection.close();
			}
		}
	}

	private RedisClient sentinelClient() {
		RedisClient result = this.sentinelClient;
		if (result == null) {
			synchronized (this) {
				result = this.sentinelClient;
				if (result == null) {
					result = RedisClient.create(this.resources, RedisUris.sentinelUri(this.config));
					result.setOptions(LettuceConnectionFactory.baseOptions(this.config));
					result.setDefaultTimeout(this.config.getCommandTimeout());
					this.sentinelClient = result;
				}
			}
		}
		return result;
	}

	private Target discoverMasterReplica() {
		RuntimeException lastFailure = null;
		for (RedisNodeAddress node : this.config.getNodes()) {
			Target target = new Target(node.getHost(), node.getPort());
			RedisClient client = this.clients.computeIfAbsent(target, this::createClient);
			StatefulRedisConnection<byte[], byte[]> connection = null;
			try {
				connection = client.connect(ByteArrayCodec.INSTANCE);
				if (hasMasterRole(connection)) {
					return target;
				}
			}
			catch (RuntimeException ex) {
				lastFailure = ex;
			}
			finally {
				if (connection != null) {
					connection.close();
				}
			}
		}
		throw new RedisConnectionException("No current master is available for the master/replica transaction",
				lastFailure);
	}

	private Target discoverClusterMaster(Integer slot) {
		StatefulConnection<byte[], byte[]> connection = this.topologyConnection.get();
		if (!(connection instanceof io.lettuce.core.cluster.api.StatefulRedisClusterConnection)) {
			throw new RedisConnectionException("Cluster topology connection is unavailable");
		}
		Partitions partitions = ((io.lettuce.core.cluster.api.StatefulRedisClusterConnection<byte[], byte[]>) connection)
			.getPartitions();
		return masterFromPartitions(partitions, slot);
	}

	private Target masterFromPartitions(Partitions partitions, Integer slot) {
		List<RedisClusterNode> nodes = new ArrayList<>(partitions.getPartitions());
		for (RedisClusterNode node : nodes) {
			if (node == null || !node.is(RedisClusterNode.NodeFlag.MASTER) || node.getUri() == null) {
				continue;
			}
			if (slot == null || (node.getSlots() != null && node.getSlots().contains(slot))) {
				return new Target(node.getUri().getHost(), node.getUri().getPort());
			}
		}
		throw new RedisConnectionException("No current master owns transaction slot " + slot);
	}

	private static void validateMaster(StatefulConnection<byte[], byte[]> connection) {
		if (!(connection instanceof StatefulRedisConnection)) {
			throw new RedisConnectionException("Transaction connection is not a direct Redis connection");
		}
		StatefulRedisConnection<byte[], byte[]> redis = (StatefulRedisConnection<byte[], byte[]>) connection;
		redis.sync().ping();
		if (!hasMasterRole(redis)) {
			throw new RedisConnectionException("Transaction target is no longer a Redis master");
		}
	}

	private static boolean hasMasterRole(StatefulRedisConnection<byte[], byte[]> connection) {
		List<Object> role = connection.sync().role();
		if (role.isEmpty()) {
			return false;
		}
		Object value = role.get(0);
		String name = (value instanceof byte[]) ? new String((byte[]) value, StandardCharsets.UTF_8)
				: String.valueOf(value);
		return "master".equalsIgnoreCase(name);
	}

	void updateCommandTimeout(Duration timeout) {
		for (RedisClient client : this.clients.values()) {
			client.setDefaultTimeout(timeout);
		}
		RedisClient sentinel = this.sentinelClient;
		if (sentinel != null) {
			sentinel.setDefaultTimeout(timeout);
		}
	}

	@Override
	public void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		for (BlockingCommandPool pool : this.pools.values()) {
			pool.close();
		}
		for (RedisClient client : this.clients.values()) {
			client.shutdown();
		}
		RedisClient sentinel = this.sentinelClient;
		if (sentinel != null) {
			sentinel.shutdown();
		}
		this.pools.clear();
		this.clients.clear();
	}

	private static final class Target {

		private final String host;

		private final int port;

		Target(String host, int port) {
			this.host = host;
			this.port = port;
		}

		@Override
		public boolean equals(Object other) {
			if (!(other instanceof Target)) {
				return false;
			}
			Target target = (Target) other;
			return this.port == target.port && this.host.equals(target.host);
		}

		@Override
		public int hashCode() {
			return 31 * this.host.hashCode() + this.port;
		}

	}

}

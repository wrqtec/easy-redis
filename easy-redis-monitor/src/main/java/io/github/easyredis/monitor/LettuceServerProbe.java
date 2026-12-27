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
package io.github.easyredis.monitor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.sentinel.api.sync.RedisSentinelCommands;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.ListOfMapsOutput;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.CommandType;
import io.lettuce.core.resource.ClientResources;

import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.transport.EasyRedisClientResources;

final class LettuceServerProbe implements MonitorProbe<ServerSnapshot> {

	private final EasyRedisInstanceConfig config;

	private final MonitorCollectionSettings settings;

	private final MonitorAddressResolver addressResolver;

	private final EasyRedisClientResources resourceHolder;

	private final ClientResources resources;

	private final RedisClient dataClient;

	private final RedisClient sentinelClient;

	private final List<RedisURI> dataUris;

	private final RedisURI sentinelUri;

	private final AtomicBoolean closed = new AtomicBoolean();

	private final Map<String, StatefulRedisConnection<String, String>> dataConnections = new LinkedHashMap<>();

	private RedisClient sentinelDataClient;

	private io.lettuce.core.sentinel.api.StatefulRedisSentinelConnection<String, String> sentinelConnection;

	LettuceServerProbe(EasyRedisInstanceConfig config, MonitorCollectionSettings settings,
			MonitorAddressResolver addressResolver) {
		this.config = config;
		this.settings = settings;
		this.addressResolver = addressResolver;
		this.resourceHolder = EasyRedisClientResources
			.owned(ClientResourcesSettings.builder().ioThreads(1).computationThreads(1).build());
		this.resources = this.resourceHolder.acquire();
		this.dataUris = config.getMode() == RedisMode.SENTINEL ? java.util.Collections.emptyList()
				: MonitorRedisUris.dataUris(config, settings.getTimeout(), addressResolver);
		this.sentinelUri = config.getMode() == RedisMode.SENTINEL
				? MonitorRedisUris.sentinelUri(config, settings.getTimeout(), addressResolver) : null;
		RedisClient createdDataClient = null;
		RedisClient createdSentinelClient = null;
		try {
			if (this.sentinelUri != null) {
				createdSentinelClient = RedisClient.create(this.resources, this.sentinelUri);
			}
			else {
				createdDataClient = RedisClient.create(this.resources, this.dataUris.get(0));
			}
		}
		catch (RuntimeException ex) {
			if (createdDataClient != null) {
				createdDataClient.shutdown();
			}
			if (createdSentinelClient != null) {
				createdSentinelClient.shutdown();
			}
			this.resourceHolder.release();
			throw ex;
		}
		this.dataClient = createdDataClient;
		this.sentinelClient = createdSentinelClient;
	}

	@Override
	public ServerSnapshot collect() {
		switch (this.config.getMode()) {
			case CLUSTER:
				return probeCluster();
			case SENTINEL:
				return probeSentinel();
			default:
				return probeDataNodes(this.dataUris, null, null, null);
		}
	}

	private ServerSnapshot probeDataNodes(List<RedisURI> uris, ClusterStatus clusterStatus,
			List<ClusterNode> clusterNodes, SentinelSnapshot sentinel) {
		Map<String, ServerInfo> info = new LinkedHashMap<>();
		Map<String, String> failures = new LinkedHashMap<>();
		RuntimeException lastFailure = null;
		for (RedisURI uri : uris) {
			String node = uri.getHost() + ":" + uri.getPort();
			try {
				StatefulRedisConnection<String, String> connection = this.dataConnections.get(node);
				if (connection == null || !connection.isOpen()) {
					closeDataConnection(node);
					connection = connect(uri);
					this.dataConnections.put(node, connection);
				}
				RedisCommands<String, String> commands = connection.sync();
				if (!"PONG".equalsIgnoreCase(commands.ping())) {
					throw new IllegalStateException("Redis monitor PING failed");
				}
				info.put(node, new RedisInfoParser().parse(commands.info()));
			}
			catch (RuntimeException ex) {
				failures.put(node, ex.getClass().getName());
				lastFailure = ex;
			}
		}
		if (info.isEmpty() && lastFailure != null) {
			throw lastFailure;
		}
		return new ServerSnapshot(info, failures, clusterStatus,
				clusterNodes == null ? java.util.Collections.emptyList() : clusterNodes, sentinel);
	}

	private ServerSnapshot probeCluster() {
		RuntimeException lastFailure = null;
		for (RedisURI seed : this.dataUris) {
			try {
				RedisCommands<String, String> commands = connection(seed).sync();
				if (!"PONG".equalsIgnoreCase(commands.ping())) {
					throw new IllegalStateException("Redis monitor PING failed");
				}
				ClusterStatus status = RedisClusterParser.info(commands.clusterInfo());
				List<ClusterNode> nodes = RedisClusterParser.nodes(commands.clusterNodes(), seed.getHost());
				List<RedisURI> discovered = new ArrayList<>();
				discovered.add(seed);
				for (ClusterNode node : nodes) {
					RedisNodeAddress resolved = this.addressResolver.resolve(node.getHost(), node.getPort());
					discovered.add(MonitorRedisUris.dataUri(this.config, resolved.getHost(), resolved.getPort(),
							this.settings.getTimeout()));
				}
				return probeDataNodes(discovered, status, nodes, null);
			}
			catch (RuntimeException ex) {
				lastFailure = ex;
			}
		}
		throw lastFailure == null ? new IllegalStateException("No Redis Cluster seed available") : lastFailure;
	}

	private StatefulRedisConnection<String, String> connection(RedisURI uri) {
		String key = uri.getHost() + ":" + uri.getPort();
		StatefulRedisConnection<String, String> connection = this.dataConnections.get(key);
		if (connection == null || !connection.isOpen()) {
			closeDataConnection(key);
			connection = connect(uri);
			this.dataConnections.put(key, connection);
		}
		return connection;
	}

	private ServerSnapshot probeSentinel() {
		if (this.sentinelConnection == null || !this.sentinelConnection.isOpen()) {
			closeSentinelConnection();
			this.sentinelConnection = this.sentinelClient.connectSentinel(StringCodec.UTF8);
		}
		RedisSentinelCommands<String, String> commands = this.sentinelConnection.sync();
		if (!"PONG".equalsIgnoreCase(commands.ping())) {
			throw new IllegalStateException("Redis Sentinel monitor PING failed");
		}
		List<Map<String, String>> masters = commands.masters();
		Map<String, List<Map<String, String>>> replicas = new LinkedHashMap<>();
		Map<String, List<Map<String, String>>> sentinels = new LinkedHashMap<>();
		for (Map<String, String> master : masters) {
			String name = master.get("name");
			if (name == null || !name.matches("[a-zA-Z0-9_.:-]{1,128}")) {
				continue;
			}
			replicas.put(name, listOfMaps(commands, "replicas", name));
			sentinels.put(name, listOfMaps(commands, "sentinels", name));
		}
		SentinelSnapshot sentinel = RedisSentinelParser.snapshot(masters, replicas, sentinels);
		Map<String, String> master = commands.master(this.config.getSentinel().getMasterId());
		if (master == null || master.get("ip") == null || master.get("port") == null) {
			throw new IllegalStateException("Sentinel did not return a monitorable master address");
		}
		RedisNodeAddress resolved = this.addressResolver.resolve(master.get("ip"),
				Integer.parseInt(master.get("port")));
		RedisURI dataUri = MonitorRedisUris.dataUri(this.config, resolved.getHost(), resolved.getPort(),
				this.settings.getTimeout());
		return probeDataNodes(java.util.Collections.singletonList(dataUri), null, null, sentinel);
	}

	private List<Map<String, String>> listOfMaps(RedisSentinelCommands<String, String> commands, String subcommand,
			String masterName) {
		CommandArgs<String, String> args = new CommandArgs<>(StringCodec.UTF8).add(subcommand).add(masterName);
		return commands.dispatch(CommandType.SENTINEL, new ListOfMapsOutput<>(StringCodec.UTF8), args);
	}

	private StatefulRedisConnection<String, String> connect(RedisURI uri) {
		RedisClient client = this.dataClient;
		if (client == null) {
			if (this.sentinelDataClient == null) {
				this.sentinelDataClient = RedisClient.create(this.resources, uri);
			}
			client = this.sentinelDataClient;
		}
		return client.connect(StringCodec.UTF8, uri);
	}

	private void closeDataConnection(String node) {
		StatefulRedisConnection<String, String> old = this.dataConnections.remove(node);
		if (old != null) {
			old.close();
		}
	}

	private void closeSentinelConnection() {
		if (this.sentinelConnection != null) {
			this.sentinelConnection.close();
			this.sentinelConnection = null;
		}
	}

	@Override
	public void close() {
		if (!this.closed.compareAndSet(false, true)) {
			return;
		}
		for (StatefulRedisConnection<String, String> connection : this.dataConnections.values()) {
			connection.close();
		}
		this.dataConnections.clear();
		closeSentinelConnection();
		if (this.dataClient != null) {
			this.dataClient.shutdown();
		}
		if (this.sentinelClient != null) {
			this.sentinelClient.shutdown();
		}
		if (this.sentinelDataClient != null) {
			this.sentinelDataClient.shutdown();
		}
		this.resourceHolder.release();
	}

}

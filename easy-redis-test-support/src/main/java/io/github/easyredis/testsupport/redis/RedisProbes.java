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
package io.github.easyredis.testsupport.redis;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

import io.github.easyredis.testsupport.redis.internal.BoundedExecutor;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.sentinel.api.StatefulRedisSentinelConnection;

/**
 * Raw Lettuce probes used by the M0 contract. No Easy Redis client is involved. Each
 * operation owns and closes its client and has both Lettuce-level and outer JVM
 * deadlines.
 *
 * @author Easy Redis contributors
 */
public final class RedisProbes {

	private RedisProbes() {
	}

	/**
	 * Execute PING against a host-reachable endpoint.
	 * @param endpoint the direct or proxy-mapped endpoint
	 * @param timeout the maximum operation duration
	 * @return a non-null success or failure result
	 */
	public static RedisProbeResult ping(RedisEndpoint endpoint, Duration timeout) {
		long started = System.nanoTime();
		try {
			String response = execute(endpoint, timeout, new RedisCall<String>() {
				@Override
				public String execute(RedisCommands<String, String> commands) {
					return commands.ping();
				}
			});
			return success(endpoint, response, started, Collections.<RedisEndpoint>emptyList(),
					Collections.<String, String>emptyMap());
		}
		catch (RuntimeException ex) {
			return failure(endpoint, ex, started);
		}
	}

	/**
	 * Probe one node and collect role-specific discovery information. Redis nodes return
	 * replication metadata; Cluster nodes also return announced peers; Sentinels return
	 * their monitored master address.
	 * @param node the node to probe through its normal client endpoint
	 * @param masterName the Sentinel master name, ignored for other modes
	 * @param timeout the maximum operation duration
	 * @return a non-null success or failure result
	 */
	public static RedisProbeResult probe(RedisNode node, String masterName, Duration timeout) {
		long started = System.nanoTime();
		try {
			if (node.getRole() == RedisNodeRole.SENTINEL) {
				InetSocketAddress master = sentinelMaster(node.getClientEndpoint(), masterName, timeout);
				List<RedisEndpoint> discovered = new ArrayList<>();
				discovered.add(new RedisEndpoint(master.getHostString(), master.getPort()));
				Map<String, String> attributes = new LinkedHashMap<>();
				attributes.put("sentinel.master", master.toString());
				return success(node.getClientEndpoint(), "PONG", started, discovered, attributes);
			}
			return probeRedis(node, timeout, started);
		}
		catch (RuntimeException ex) {
			return failure(node.getClientEndpoint(), ex, started);
		}
	}

	private static RedisProbeResult probeRedis(RedisNode node, Duration timeout, long started) {
		ProbeResponse response = execute(node.getClientEndpoint(), timeout, new RedisCall<ProbeResponse>() {
			@Override
			public ProbeResponse execute(RedisCommands<String, String> commands) {
				ProbeResponse result = new ProbeResponse();
				result.response = commands.ping();
				String replication = commands.info("replication");
				result.attributes.put("replication.role", value(replication, "role"));
				result.attributes.put("replication.master_link_status", value(replication, "master_link_status"));
				result.attributes.put("replication.connected_slaves", value(replication, "connected_slaves"));
				if ("PONG".equals(result.response)) {
					String clusterEnabled = commands.info("cluster");
					if ("1".equals(value(clusterEnabled, "cluster_enabled"))) {
						String cluster = commands.clusterInfo();
						result.attributes.put("cluster.state", value(cluster, "cluster_state"));
						String clusterNodes = commands.clusterNodes();
						result.discovered.addAll(parseClusterNodes(clusterNodes));
						result.attributes.put("cluster.discovered_count", String.valueOf(result.discovered.size()));
					}
				}
				return result;
			}
		});
		return success(node.getClientEndpoint(), response.response, started, response.discovered, response.attributes);
	}

	/**
	 * Discover the current master through a raw Sentinel command.
	 * @param sentinelEndpoint a host-reachable Sentinel endpoint
	 * @param masterName the monitored master name
	 * @param timeout the maximum operation duration
	 * @return the announced container-network master address
	 */
	public static InetSocketAddress sentinelMaster(RedisEndpoint sentinelEndpoint, String masterName,
			Duration timeout) {
		return BoundedExecutor.call("Sentinel master discovery via " + sentinelEndpoint, timeout,
				new Callable<InetSocketAddress>() {
					@Override
					public InetSocketAddress call() {
						RedisClient client = client(sentinelEndpoint, timeout);
						StatefulRedisSentinelConnection<String, String> connection = null;
						try {
							connection = client.connectSentinel();
							InetSocketAddress result = (InetSocketAddress) connection.sync()
								.getMasterAddrByName(masterName);
							if (result == null) {
								throw new IllegalStateException("Sentinel has no master named " + masterName);
							}
							return result;
						}
						finally {
							close(connection, client);
						}
					}
				});
	}

	/**
	 * Discover replica addresses through a raw Sentinel command.
	 * @param sentinelEndpoint a host-reachable Sentinel endpoint
	 * @param masterName the monitored master name
	 * @param timeout the maximum operation duration
	 * @return announced container-network replica addresses
	 */
	public static List<RedisEndpoint> sentinelReplicas(RedisEndpoint sentinelEndpoint, String masterName,
			Duration timeout) {
		return BoundedExecutor.call("Sentinel replica discovery via " + sentinelEndpoint, timeout,
				new Callable<List<RedisEndpoint>>() {
					@Override
					public List<RedisEndpoint> call() {
						RedisClient client = client(sentinelEndpoint, timeout);
						StatefulRedisSentinelConnection<String, String> connection = null;
						try {
							connection = client.connectSentinel();
							List<Map<String, String>> replicas = connection.sync().slaves(masterName);
							List<RedisEndpoint> result = new ArrayList<>();
							for (Map<String, String> replica : replicas) {
								String host = replica.containsKey("hostname") && !replica.get("hostname").isEmpty()
										? replica.get("hostname") : replica.get("ip");
								result.add(new RedisEndpoint(host, Integer.parseInt(replica.get("port"))));
							}
							return Collections.unmodifiableList(result);
						}
						finally {
							close(connection, client);
						}
					}
				});
	}

	/**
	 * Discover all non-handshake peers from a raw {@code CLUSTER NODES} response.
	 * @param clusterEndpoint any host-reachable Cluster endpoint
	 * @param timeout the maximum operation duration
	 * @return announced container-network addresses in first-seen order
	 */
	public static List<RedisEndpoint> clusterNodes(RedisEndpoint clusterEndpoint, Duration timeout) {
		return execute(clusterEndpoint, timeout, new RedisCall<List<RedisEndpoint>>() {
			@Override
			public List<RedisEndpoint> execute(RedisCommands<String, String> commands) {
				commands.ping();
				return parseClusterNodes(commands.clusterNodes());
			}
		});
	}

	/**
	 * Return raw cluster metadata for assertions on state and slot coverage.
	 * @param clusterEndpoint any host-reachable Cluster endpoint
	 * @param timeout the maximum operation duration
	 * @return {@code CLUSTER INFO} text
	 */
	public static String clusterInfo(RedisEndpoint clusterEndpoint, Duration timeout) {
		return execute(clusterEndpoint, timeout, new RedisCall<String>() {
			@Override
			public String execute(RedisCommands<String, String> commands) {
				commands.ping();
				return commands.clusterInfo();
			}
		});
	}

	/**
	 * Resolve the announced master endpoint that currently owns one Cluster slot.
	 * @param clusterEndpoint any direct or client-reachable Cluster endpoint
	 * @param slot slot between 0 and 16383
	 * @param timeout the maximum operation duration
	 * @return the announced owner endpoint, or {@code null} when the slot is unassigned
	 */
	public static RedisEndpoint clusterSlotOwner(RedisEndpoint clusterEndpoint, int slot, Duration timeout) {
		if (slot < 0 || slot > 16383) {
			throw new IllegalArgumentException("Cluster slot must be between 0 and 16383");
		}
		return execute(clusterEndpoint, timeout, new RedisCall<RedisEndpoint>() {
			@Override
			public RedisEndpoint execute(RedisCommands<String, String> commands) {
				for (String line : commands.clusterNodes().split("\\R")) {
					String[] fields = line.trim().split(" ");
					if (fields.length >= 9 && !fields[2].contains("handshake") && ownsSlot(fields, slot)) {
						return parseClusterNodeEndpoint(fields[1]);
					}
				}
				return null;
			}
		});
	}

	/**
	 * Move an empty Cluster slot with raw commands and direct host mappings. The method
	 * refuses non-empty slots so that a connectivity test cannot drop keys.
	 * @param topology the Cluster topology
	 * @param slot the slot to move
	 * @param source the current master
	 * @param target the destination master
	 * @param timeout timeout for each raw command
	 */
	public static void reshardEmptySlot(RedisTopology topology, int slot, RedisNode source, RedisNode target,
			Duration timeout) {
		reshardEmptySlot(topology, slot, source, target, new ReshardControl() {
			@Override
			public long keyCount(RedisNode node, int requestedSlot) {
				return execute(node.getDirectEndpoint(), timeout,
						commands -> commands.clusterCountKeysInSlot(requestedSlot));
			}

			@Override
			public String nodeId(RedisNode node) {
				return execute(node.getDirectEndpoint(), timeout, RedisCommands::clusterMyId);
			}

			@Override
			public void importing(RedisNode node, int requestedSlot, String sourceId) {
				execute(node.getDirectEndpoint(), timeout,
						commands -> commands.clusterSetSlotImporting(requestedSlot, sourceId));
			}

			@Override
			public void migrating(RedisNode node, int requestedSlot, String targetId) {
				execute(node.getDirectEndpoint(), timeout,
						commands -> commands.clusterSetSlotMigrating(requestedSlot, targetId));
			}

			@Override
			public void stable(RedisNode node, int requestedSlot) {
				execute(node.getDirectEndpoint(), timeout, commands -> commands.clusterSetSlotStable(requestedSlot));
			}

			@Override
			public void owner(RedisNode node, int requestedSlot, String ownerId) {
				execute(node.getDirectEndpoint(), timeout,
						commands -> commands.clusterSetSlotNode(requestedSlot, ownerId));
			}
		});
	}

	static void reshardEmptySlot(RedisTopology topology, int slot, RedisNode source, RedisNode target,
			ReshardControl control) {
		if (topology.getMode() != RedisDeploymentMode.CLUSTER) {
			throw new IllegalArgumentException("Resharding requires CLUSTER mode");
		}
		if (slot < 0 || slot > 16383) {
			throw new IllegalArgumentException("Cluster slot must be between 0 and 16383");
		}
		if (source.getRole() != RedisNodeRole.MASTER || target.getRole() != RedisNodeRole.MASTER) {
			throw new IllegalArgumentException("Reshard source and target must both be masters");
		}
		if (source.getId().equals(target.getId())) {
			throw new IllegalArgumentException("Reshard source and target must be different masters");
		}
		if (control.keyCount(source, slot) != 0) {
			throw new IllegalStateException("Only empty slots can be moved by this M0 helper");
		}
		String sourceId = control.nodeId(source);
		String targetId = control.nodeId(target);
		if (sourceId.equals(targetId)) {
			throw new IllegalStateException("Reshard source and target have the same Redis Cluster node id");
		}
		try {
			control.importing(target, slot, sourceId);
			control.migrating(source, slot, targetId);
			for (RedisNode node : topology.getNodes(RedisNodeRole.MASTER)) {
				control.owner(node, slot, targetId);
			}
		}
		catch (RuntimeException | Error original) {
			List<Throwable> recoveryFailures = recoverSlot(topology, slot, sourceId, control);
			if (!recoveryFailures.isEmpty()) {
				IllegalStateException failure = new IllegalStateException("Cluster slot rollback failed; "
						+ "discard this Redis test environment instead of running further tests", original);
				for (Throwable recoveryFailure : recoveryFailures) {
					failure.addSuppressed(recoveryFailure);
				}
				throw failure;
			}
			throw original;
		}
	}

	private static List<Throwable> recoverSlot(RedisTopology topology, int slot, String sourceId,
			ReshardControl control) {
		List<Throwable> failures = new ArrayList<>();
		for (RedisNode node : topology.getNodes(RedisNodeRole.MASTER)) {
			try {
				control.stable(node, slot);
			}
			catch (RuntimeException | Error ex) {
				failures.add(ex);
			}
			try {
				control.owner(node, slot, sourceId);
			}
			catch (RuntimeException | Error ex) {
				failures.add(ex);
			}
		}
		return failures;
	}

	private static <T> T execute(RedisEndpoint endpoint, Duration timeout, RedisCall<T> action) {
		return BoundedExecutor.call("raw Lettuce command via " + endpoint, timeout, new Callable<T>() {
			@Override
			public T call() {
				RedisClient client = client(endpoint, timeout);
				StatefulRedisConnection<String, String> connection = null;
				try {
					connection = client.connect();
					return action.execute(connection.sync());
				}
				finally {
					close(connection, client);
				}
			}
		});
	}

	private static RedisClient client(RedisEndpoint endpoint, Duration timeout) {
		RedisClient client = RedisClient.create(endpoint.toRedisUri(timeout));
		client.setOptions(
				ClientOptions.builder().autoReconnect(false).timeoutOptions(TimeoutOptions.enabled(timeout)).build());
		return client;
	}

	private static void close(AutoCloseable connection, RedisClient client) {
		if (connection != null) {
			try {
				connection.close();
			}
			catch (Exception ex) {
				client.shutdown(Duration.ZERO, Duration.ofMillis(100));
				throw new IllegalStateException("Failed to close Lettuce connection", ex);
			}
		}
		client.shutdown(Duration.ZERO, Duration.ofMillis(100));
	}

	static List<RedisEndpoint> parseClusterNodes(String clusterNodes) {
		Set<RedisEndpoint> endpoints = new LinkedHashSet<>();
		for (String line : clusterNodes.split("\\R")) {
			String[] fields = line.trim().split(" ");
			if (fields.length < 3 || fields[2].contains("handshake")) {
				continue;
			}
			RedisEndpoint endpoint = parseClusterNodeEndpoint(fields[1]);
			if (endpoint != null) {
				endpoints.add(endpoint);
			}
		}
		return new ArrayList<>(endpoints);
	}

	private static RedisEndpoint parseClusterNodeEndpoint(String field) {
		if (field.isEmpty() || field.startsWith(":")) {
			return null;
		}
		String address = field.split("@", 2)[0];
		int colon = address.lastIndexOf(':');
		if (colon < 1) {
			return null;
		}
		String host = address.substring(0, colon);
		int hostnameSeparator = field.indexOf(',');
		if (hostnameSeparator >= 0 && hostnameSeparator + 1 < field.length()) {
			host = field.substring(hostnameSeparator + 1);
		}
		if (host.startsWith("[") && host.endsWith("]")) {
			host = host.substring(1, host.length() - 1);
		}
		return new RedisEndpoint(host, Integer.parseInt(address.substring(colon + 1)));
	}

	private static boolean ownsSlot(String[] fields, int slot) {
		for (int index = 8; index < fields.length; index++) {
			String range = fields[index];
			if (range.isEmpty() || range.startsWith("[")) {
				continue;
			}
			int separator = range.indexOf('-');
			try {
				int start = Integer.parseInt(separator < 0 ? range : range.substring(0, separator));
				int end = Integer.parseInt(separator < 0 ? range : range.substring(separator + 1));
				if (slot >= start && slot <= end) {
					return true;
				}
			}
			catch (NumberFormatException ignored) {
				// Ignore non-slot metadata while looking for a concrete owner.
			}
		}
		return false;
	}

	private static String value(String info, String key) {
		for (String line : info.split("\\R")) {
			if (line.startsWith(key + ':')) {
				return line.substring(key.length() + 1).trim();
			}
		}
		return "";
	}

	private static RedisProbeResult success(RedisEndpoint endpoint, String response, long started,
			List<RedisEndpoint> discovered, Map<String, String> attributes) {
		return new RedisProbeResult(endpoint, true, response, null, System.nanoTime() - started, discovered,
				attributes);
	}

	private static RedisProbeResult failure(RedisEndpoint endpoint, RuntimeException failure, long started) {
		return new RedisProbeResult(endpoint, false, null, failure.toString(), System.nanoTime() - started,
				Collections.<RedisEndpoint>emptyList(), Collections.<String, String>emptyMap());
	}

	private interface RedisCall<T> {

		T execute(RedisCommands<String, String> commands);

	}

	/** Injecting seam for reshard control commands so rollback is unit-testable. */
	interface ReshardControl {

		long keyCount(RedisNode node, int slot);

		String nodeId(RedisNode node);

		void importing(RedisNode node, int slot, String sourceId);

		void migrating(RedisNode node, int slot, String targetId);

		void stable(RedisNode node, int slot);

		void owner(RedisNode node, int slot, String ownerId);

	}

	private static final class ProbeResponse {

		private String response;

		private final List<RedisEndpoint> discovered = new ArrayList<>();

		private final Map<String, String> attributes = new LinkedHashMap<>();

	}

}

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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

import io.lettuce.core.ReadFrom;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.cluster.api.async.AsyncExecutions;
import io.lettuce.core.cluster.models.partitions.Partitions;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;

/**
 * Establishes the initial per-node connections used by Lettuce cluster routing. Lettuce 7
 * rejects commands while these futures are pending in {@code REJECT_COMMANDS} mode,
 * whereas Lettuce 6 waits for them inline. All attempts share one command-timeout
 * deadline so the two versions expose the same bounded behavior.
 */
final class ClusterConnectionReadiness {

	private ClusterConnectionReadiness() {
	}

	static void awaitReady(Partitions partitions, ReadFrom readFrom, Integer slot, Duration timeout,
			String instanceName, BiFunction<String, Integer, ? extends CompletableFuture<?>> connectionProvider,
			Function<Predicate<RedisClusterNode>, AsyncExecutions<?>> readConnectionProvider) {
		List<RedisClusterNode> targets = targets(partitions, readFrom, slot, instanceName);
		Map<String, CompletableFuture<?>> futures = new LinkedHashMap<>();
		Set<String> addresses = new HashSet<>();
		for (RedisClusterNode target : targets) {
			addresses.add(address(target));
		}
		long timeoutNanos = timeout.toNanos();
		long deadline = System.nanoTime() + timeoutNanos;
		try {
			for (RedisClusterNode target : targets) {
				CompletableFuture<?> future = connectionProvider.apply(target.getUri().getHost(),
						target.getUri().getPort());
				if (future == null) {
					throw failure(instanceName, target.getNodeId(), timeout, "returned no connection future", null);
				}
				futures.put(target.getNodeId(), future);
			}
			if (readFrom != ReadFrom.MASTER && readFrom != ReadFrom.UPSTREAM) {
				if (readConnectionProvider == null) {
					throw failure(instanceName, "read-selection", timeout, "has no read connection provider", null);
				}
				AsyncExecutions<?> reads = readConnectionProvider.apply(node -> addresses.contains(address(node)));
				if (reads == null || reads.nodes().size() != targets.size()) {
					throw failure(instanceName, "read-selection", timeout, "did not select every required node", null);
				}
				for (RedisClusterNode target : targets) {
					boolean selected = reads.nodes().stream().anyMatch(node -> address(node).equals(address(target)));
					if (!selected) {
						throw failure(instanceName, target.getNodeId(), timeout, "has no read connection", null);
					}
				}
				for (Map.Entry<RedisClusterNode, ? extends CompletableFuture<?>> entry : reads.asMap().entrySet()) {
					CompletableFuture<?> future = entry.getValue();
					if (future == null) {
						throw failure(instanceName, entry.getKey().getNodeId(), timeout, "returned no read future",
								null);
					}
					futures.put("read:" + entry.getKey().getNodeId(), future);
				}
			}
			for (Map.Entry<String, CompletableFuture<?>> entry : futures.entrySet()) {
				long remaining = deadline - System.nanoTime();
				if (remaining <= 0L) {
					throw failure(instanceName, entry.getKey(), timeout, "timed out", null);
				}
				try {
					if (entry.getValue().get(remaining, TimeUnit.NANOSECONDS) == null) {
						throw failure(instanceName, entry.getKey(), timeout, "completed without a connection", null);
					}
				}
				catch (TimeoutException ex) {
					throw failure(instanceName, entry.getKey(), timeout, "timed out", ex);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw failure(instanceName, entry.getKey(), timeout, "was interrupted", ex);
				}
				catch (ExecutionException ex) {
					throw failure(instanceName, entry.getKey(), timeout, "failed", ex.getCause());
				}
			}
		}
		catch (RuntimeException | Error ex) {
			for (CompletableFuture<?> future : futures.values()) {
				if (!future.isDone()) {
					future.cancel(true);
				}
			}
			throw ex;
		}
	}

	private static List<RedisClusterNode> targets(Partitions partitions, ReadFrom readFrom, Integer slot,
			String instanceName) {
		if (partitions == null) {
			throw new RedisConnectionException("Cluster topology is unavailable for instance '" + instanceName + "'");
		}
		List<RedisClusterNode> masters = new ArrayList<>();
		List<RedisClusterNode> replicas = new ArrayList<>();
		for (RedisClusterNode node : partitions.getPartitions()) {
			if (!isUsable(node)) {
				continue;
			}
			if (node.is(RedisClusterNode.NodeFlag.MASTER) || node.is(RedisClusterNode.NodeFlag.UPSTREAM)) {
				masters.add(node);
			}
			else if (node.is(RedisClusterNode.NodeFlag.SLAVE) || node.is(RedisClusterNode.NodeFlag.REPLICA)) {
				replicas.add(node);
			}
		}
		if (slot != null) {
			masters.removeIf(node -> node.getSlots() == null || !node.getSlots().contains(slot));
		}
		if (masters.isEmpty()) {
			throw new RedisConnectionException(
					"Cluster instance '" + instanceName + "' has no usable master for requested slot " + slot);
		}
		List<RedisClusterNode> result = new ArrayList<>(masters);
		if (readFrom != ReadFrom.MASTER && readFrom != ReadFrom.UPSTREAM) {
			result.addAll(replicas);
		}
		Map<String, RedisClusterNode> unique = new LinkedHashMap<>();
		for (RedisClusterNode node : result) {
			unique.putIfAbsent(node.getNodeId(), node);
		}
		return new ArrayList<>(unique.values());
	}

	private static boolean isUsable(RedisClusterNode node) {
		return node != null && node.getNodeId() != null && !node.getNodeId().isEmpty() && node.getUri() != null
				&& node.getUri().getHost() != null && !node.getUri().getHost().isEmpty() && node.getUri().getPort() > 0
				&& !node.is(RedisClusterNode.NodeFlag.FAIL) && !node.is(RedisClusterNode.NodeFlag.EVENTUAL_FAIL)
				&& !node.is(RedisClusterNode.NodeFlag.HANDSHAKE) && !node.is(RedisClusterNode.NodeFlag.NOADDR);
	}

	private static String address(RedisClusterNode node) {
		return (node == null || node.getUri() == null) ? "" : node.getUri().getHost() + ":" + node.getUri().getPort();
	}

	private static RedisConnectionException failure(String instanceName, String nodeId, Duration timeout, String reason,
			Throwable cause) {
		return new RedisConnectionException("Cluster node '" + nodeId + "' for instance '" + instanceName + "' "
				+ reason + " within command timeout " + timeout.toMillis() + " ms", cause);
	}

}

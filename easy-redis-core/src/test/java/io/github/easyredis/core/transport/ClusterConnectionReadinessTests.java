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

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import java.util.function.Predicate;

import io.lettuce.core.ReadFrom;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.cluster.api.async.AsyncExecutions;
import io.lettuce.core.cluster.models.partitions.Partitions;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClusterConnectionReadinessTests {

	@Test
	void masterReadWaitsForEveryMasterButNotReplicas() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0),
				node("m2", RedisClusterNode.NodeFlag.MASTER, 1), node("r1", RedisClusterNode.NodeFlag.REPLICA));
		List<String> requested = new ArrayList<>();

		await(partitions, ReadFrom.MASTER, null, (host, port) -> {
			requested.add(host);
			return CompletableFuture.completedFuture(new Object());
		});

		assertThat(requested).containsExactly("m1.test", "m2.test");
	}

	@Test
	void replicaReadWaitsForMastersAndReplicas() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0),
				node("r1", RedisClusterNode.NodeFlag.SLAVE));
		List<String> requested = new ArrayList<>();

		await(partitions, ReadFrom.REPLICA_PREFERRED, null, (host, port) -> {
			requested.add(host);
			return CompletableFuture.completedFuture(new Object());
		});

		assertThat(requested).containsExactly("m1.test", "r1.test");
	}

	@Test
	void allConnectionsAreTriggeredBeforeAnyWait() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0),
				node("m2", RedisClusterNode.NodeFlag.MASTER, 1));
		CompletableFuture<Object> first = new CompletableFuture<>();

		await(partitions, ReadFrom.MASTER, null, (host, port) -> {
			if (host.equals("m1.test")) {
				return first;
			}
			first.complete(new Object());
			return CompletableFuture.completedFuture(new Object());
		});

		assertThat(first).isCompleted();
	}

	@Test
	void missingSlotOwnerFailsBeforeStartingAConnection() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0));
		AtomicInteger calls = new AtomicInteger();

		assertThatThrownBy(() -> await(partitions, ReadFrom.MASTER, 42, (host, port) -> {
			calls.incrementAndGet();
			return CompletableFuture.completedFuture(new Object());
		})).isInstanceOf(RedisConnectionException.class).hasMessageContaining("slot 42");

		assertThat(calls).hasValue(0);
	}

	@Test
	void unavailableSlotOwnerIsNotTreatedAsReady() {
		RedisClusterNode failed = node("m1", RedisClusterNode.NodeFlag.MASTER, 0);
		failed.setFlags(EnumSet.of(RedisClusterNode.NodeFlag.MASTER, RedisClusterNode.NodeFlag.FAIL));

		assertThatThrownBy(() -> await(partitions(failed), ReadFrom.MASTER, 0,
				(host, port) -> CompletableFuture.completedFuture(new Object())))
			.isInstanceOf(RedisConnectionException.class)
			.hasMessageContaining("no usable master");
	}

	@Test
	void timeoutCancelsEveryPendingConnection() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0),
				node("m2", RedisClusterNode.NodeFlag.MASTER, 1));
		CompletableFuture<Object> first = new CompletableFuture<>();
		CompletableFuture<Object> second = new CompletableFuture<>();

		assertThatThrownBy(() -> await(partitions, ReadFrom.MASTER, null, Duration.ofMillis(30),
				(host, port) -> host.equals("m1.test") ? first : second))
			.isInstanceOf(RedisConnectionException.class)
			.hasMessageContaining("orders")
			.hasMessageContaining("30 ms")
			.hasMessageContaining("timed out");

		assertThat(first).isCancelled();
		assertThat(second).isCancelled();
	}

	@Test
	void partialFailureCancelsOtherPendingConnections() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0),
				node("m2", RedisClusterNode.NodeFlag.MASTER, 1));
		CompletableFuture<Object> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("dial failed"));
		CompletableFuture<Object> pending = new CompletableFuture<>();

		assertThatThrownBy(() -> await(partitions, ReadFrom.MASTER, null,
				(host, port) -> host.equals("m1.test") ? failed : pending))
			.isInstanceOf(RedisConnectionException.class)
			.hasMessageContaining("m1")
			.hasRootCauseMessage("dial failed");

		assertThat(pending).isCancelled();
	}

	@Test
	void immediateProviderFailureCancelsEarlierAttempts() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0),
				node("m2", RedisClusterNode.NodeFlag.MASTER, 1));
		CompletableFuture<Object> pending = new CompletableFuture<>();

		assertThatThrownBy(() -> await(partitions, ReadFrom.MASTER, null, (host, port) -> {
			if (host.equals("m1.test")) {
				return pending;
			}
			throw new IllegalStateException("unknown node");
		})).isInstanceOf(IllegalStateException.class).hasMessage("unknown node");

		assertThat(pending).isCancelled();
	}

	@Test
	void interruptionIsRestoredAndPendingConnectionsAreCancelled() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0));
		CompletableFuture<Object> pending = new CompletableFuture<>();
		Thread.currentThread().interrupt();

		assertThatThrownBy(() -> await(partitions, ReadFrom.MASTER, null, (host, port) -> pending))
			.isInstanceOf(RedisConnectionException.class)
			.hasMessageContaining("interrupted");

		assertThat(Thread.interrupted()).isTrue();
		assertThat(pending).isCancelled();
	}

	@Test
	void readSelectionMustCoverEveryTarget() {
		Partitions partitions = partitions(node("m1", RedisClusterNode.NodeFlag.MASTER, 0),
				node("r1", RedisClusterNode.NodeFlag.REPLICA));

		assertThatThrownBy(() -> ClusterConnectionReadiness.awaitReady(partitions, ReadFrom.REPLICA, null,
				Duration.ofSeconds(1), "orders", (host, port) -> CompletableFuture.completedFuture(new Object()),
				predicate -> readExecutions(new Partitions(), predicate)))
			.isInstanceOf(RedisConnectionException.class)
			.hasMessageContaining("did not select every required node");
	}

	private static void await(Partitions partitions, ReadFrom readFrom, Integer slot,
			java.util.function.BiFunction<String, Integer, ? extends CompletableFuture<?>> provider) {
		await(partitions, readFrom, slot, Duration.ofSeconds(1), provider);
	}

	private static void await(Partitions partitions, ReadFrom readFrom, Integer slot, Duration timeout,
			java.util.function.BiFunction<String, Integer, ? extends CompletableFuture<?>> provider) {
		ClusterConnectionReadiness.awaitReady(partitions, readFrom, slot, timeout, "orders", provider,
				predicate -> readExecutions(partitions, predicate));
	}

	@SuppressWarnings("unchecked")
	private static AsyncExecutions<?> readExecutions(Partitions partitions, Predicate<RedisClusterNode> predicate) {
		Map<RedisClusterNode, CompletableFuture<String>> selected = new LinkedHashMap<>();
		for (RedisClusterNode node : partitions.getPartitions()) {
			if (predicate.test(node)) {
				selected.put(node, CompletableFuture.completedFuture("PONG"));
			}
		}
		return (AsyncExecutions<String>) Proxy.newProxyInstance(ClusterConnectionReadinessTests.class.getClassLoader(),
				new Class<?>[] { AsyncExecutions.class }, (proxy, method, args) -> {
					switch (method.getName()) {
						case "nodes":
							return selected.keySet();
						case "asMap":
							return selected;
						default:
							throw new UnsupportedOperationException(method.getName());
					}
				});
	}

	private static Partitions partitions(RedisClusterNode... nodes) {
		Partitions partitions = new Partitions();
		Arrays.stream(nodes).forEach(partitions::add);
		return partitions;
	}

	private static RedisClusterNode node(String nodeId, RedisClusterNode.NodeFlag role, Integer... slots) {
		RedisClusterNode node = new RedisClusterNode();
		node.setNodeId(nodeId);
		node.setUri(RedisURI.create(nodeId + ".test", 6379));
		node.setFlags(EnumSet.of(role));
		node.setSlots(Arrays.asList(slots));
		return node;
	}

}

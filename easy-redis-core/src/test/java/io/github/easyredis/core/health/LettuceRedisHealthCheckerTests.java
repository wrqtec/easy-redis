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
package io.github.easyredis.core.health;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.api.async.RedisAdvancedClusterAsyncCommands;
import io.lettuce.core.cluster.models.partitions.Partitions;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode.NodeFlag;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.HealthCheckSettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link LettuceRedisHealthChecker} using JDK dynamic proxies, mirroring the
 * approach of the ops test support.
 *
 * @author Easy Redis contributors
 */
class LettuceRedisHealthCheckerTests {

	private static final HealthCheckSettings FAST = HealthCheckSettings.builder()
		.probeTimeout(Duration.ofMillis(200))
		.cacheTtl(Duration.ofSeconds(30))
		.build();

	@Test
	void pingSuccessReportsUpForStandalone() {
		ProbeStub stub = new ProbeStub();
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.STANDALONE, standaloneConnection(stub)), FAST);
		RedisHealth health = checker.check();
		assertThat(health.getStatus()).isEqualTo(RedisHealthStatus.UP);
		assertThat(health.getDetails()).containsEntry("mode", "standalone");
		assertThat(stub.pingCount).hasValue(1);
		assertThat(checker.instanceName()).isEqualTo("test");
	}

	@Test
	void cachedResultIsReusedWithinTtl() {
		ProbeStub stub = new ProbeStub();
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.STANDALONE, standaloneConnection(stub)), FAST);
		RedisHealth first = checker.check();
		RedisHealth second = checker.check();
		assertThat(second).isSameAs(first);
		assertThat(stub.pingCount).hasValue(1);
	}

	@Test
	void zeroCacheTtlProbesEveryCheck() {
		ProbeStub stub = new ProbeStub();
		HealthCheckSettings noCache = HealthCheckSettings.builder()
			.probeTimeout(Duration.ofMillis(200))
			.cacheTtl(Duration.ZERO)
			.build();
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.STANDALONE, standaloneConnection(stub)), noCache);
		checker.check();
		checker.check();
		assertThat(stub.pingCount).hasValue(2);
	}

	@Test
	void pingFailureReportsDownWithErrorType() {
		ProbeStub stub = new ProbeStub();
		stub.pingFuture = failedFuture(new RedisConnectionException("refused"));
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.STANDALONE, standaloneConnection(stub)), FAST);
		RedisHealth health = checker.check();
		assertThat(health.getStatus()).isEqualTo(RedisHealthStatus.DOWN);
		assertThat(health.getDetails()).containsEntry("lastErrorType", "RedisConnectionException");
	}

	@Test
	void pingTimeoutReportsDown() {
		ProbeStub stub = new ProbeStub();
		stub.pingFuture = new CompletableFuture<>(); // never completes
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.STANDALONE, standaloneConnection(stub)), FAST);
		RedisHealth health = checker.check();
		assertThat(health.getStatus()).isEqualTo(RedisHealthStatus.DOWN);
		assertThat(health.getDetails()).containsEntry("lastErrorType", "TimeoutException");
	}

	@Test
	void clusterWithFullSlotCoverageReportsUp() {
		ProbeStub stub = new ProbeStub();
		Partitions partitions = partitions(master("m1", 0, 8191), master("m2", 8192, 16383));
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.CLUSTER, clusterConnection(stub, partitions)), FAST);
		RedisHealth health = checker.check();
		assertThat(health.getStatus()).isEqualTo(RedisHealthStatus.UP);
		assertThat(health.getDetails()).containsEntry("masterCount", 2)
			.containsEntry("slotsCovered", 16384L)
			.containsEntry("mode", "cluster");
	}

	@Test
	void clusterWithMissingSlotsReportsDegraded() {
		ProbeStub stub = new ProbeStub();
		Partitions partitions = partitions(master("m1", 0, 100));
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.CLUSTER, clusterConnection(stub, partitions)), FAST);
		RedisHealth health = checker.check();
		assertThat(health.getStatus()).isEqualTo(RedisHealthStatus.DEGRADED);
		assertThat(health.getDetails()).containsEntry("slotsCovered", 101L);
	}

	@Test
	void clusterWithoutMasterReportsDegraded() {
		ProbeStub stub = new ProbeStub();
		RedisClusterNode replica = new RedisClusterNode();
		replica.setNodeId("r1");
		replica.setFlags(EnumSet.of(NodeFlag.REPLICA));
		Partitions partitions = partitions(replica);
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.CLUSTER, clusterConnection(stub, partitions)), FAST);
		RedisHealth health = checker.check();
		assertThat(health.getStatus()).isEqualTo(RedisHealthStatus.DEGRADED);
		assertThat(health.getDetails()).containsEntry("masterCount", 0);
	}

	@Test
	void clusterWithEmptyTopologyReportsDown() {
		ProbeStub stub = new ProbeStub();
		Partitions partitions = partitions();
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.CLUSTER, clusterConnection(stub, partitions)), FAST);
		assertThat(checker.check().getStatus()).isEqualTo(RedisHealthStatus.DOWN);
	}

	@Test
	void clusterTopologyReadFailureReportsUnknown() {
		ProbeStub stub = new ProbeStub();
		stub.partitionsFailure = new RedisConnectionException("no topology");
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.CLUSTER, clusterConnection(stub, null)), FAST);
		RedisHealth health = checker.check();
		assertThat(health.getStatus()).isEqualTo(RedisHealthStatus.UNKNOWN);
		assertThat(health.getDetails()).containsEntry("lastErrorType", "RedisConnectionException");
	}

	@Test
	void concurrentChecksProbeOnlyOnce() throws Exception {
		ProbeStub stub = new ProbeStub();
		stub.pingFuture = new CompletableFuture<>(); // blocks until completed below
		LettuceRedisHealthChecker checker = new LettuceRedisHealthChecker(
				factory(RedisMode.STANDALONE, standaloneConnection(stub)), FAST);
		int threads = 20;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<RedisHealth> results = Collections.synchronizedList(new ArrayList<>());
		List<Thread> workers = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			Thread thread = new Thread(() -> {
				ready.countDown();
				try {
					go.await();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					return;
				}
				results.add(checker.check());
			});
			workers.add(thread);
			thread.start();
		}
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		go.countDown();
		waitFor(() -> stub.pingCount.get() == 1);
		stub.pingFuture.complete("PONG");
		for (Thread worker : workers) {
			worker.join(5000);
		}
		assertThat(stub.pingCount).hasValue(1);
		assertThat(results).hasSize(threads);
		assertThat(results).allMatch((health) -> health.getStatus() == RedisHealthStatus.UP
				|| health.getStatus() == RedisHealthStatus.UNKNOWN);
	}

	private static void waitFor(Check probe) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (!probe.ok() && System.nanoTime() < deadline) {
			Thread.sleep(5);
		}
		assertThat(probe.ok()).isTrue();
	}

	private static RedisClusterNode master(String nodeId, int slotFrom, int slotTo) {
		RedisClusterNode node = new RedisClusterNode();
		node.setNodeId(nodeId);
		List<Integer> slots = new ArrayList<>();
		for (int slot = slotFrom; slot <= slotTo; slot++) {
			slots.add(slot);
		}
		node.setSlots(slots);
		node.setFlags(EnumSet.of(NodeFlag.MASTER));
		return node;
	}

	private static Partitions partitions(RedisClusterNode... nodes) {
		Partitions partitions = new Partitions();
		for (RedisClusterNode node : nodes) {
			partitions.addPartition(node);
		}
		partitions.updateCache();
		return partitions;
	}

	private static <T> CompletableFuture<T> failedFuture(Throwable ex) {
		CompletableFuture<T> future = new CompletableFuture<>();
		future.completeExceptionally(ex);
		return future;
	}

	private interface Check {

		boolean ok();

	}

	/** Mutable stub driving the fake connections. */
	private static final class ProbeStub {

		final AtomicInteger pingCount = new AtomicInteger();

		volatile CompletableFuture<String> pingFuture = CompletableFuture.completedFuture("PONG");

		volatile RuntimeException partitionsFailure;

	}

	@SuppressWarnings("unchecked")
	private static StatefulRedisConnection<byte[], byte[]> standaloneConnection(ProbeStub stub) {
		Object async = Proxy.newProxyInstance(LettuceRedisHealthCheckerTests.class.getClassLoader(),
				new Class<?>[] { RedisAsyncCommands.class }, (proxy, method, args) -> {
					if (method.getName().equals("ping")) {
						stub.pingCount.incrementAndGet();
						return redisFuture(stub.pingFuture);
					}
					throw new UnsupportedOperationException("unexpected call " + method.getName());
				});
		return (StatefulRedisConnection<byte[], byte[]>) Proxy.newProxyInstance(
				LettuceRedisHealthCheckerTests.class.getClassLoader(), new Class<?>[] { StatefulRedisConnection.class },
				connectionHandler(async, null));
	}

	@SuppressWarnings("unchecked")
	private static StatefulRedisClusterConnection<byte[], byte[]> clusterConnection(ProbeStub stub,
			Partitions partitions) {
		Object async = Proxy.newProxyInstance(LettuceRedisHealthCheckerTests.class.getClassLoader(),
				new Class<?>[] { RedisAdvancedClusterAsyncCommands.class }, (proxy, method, args) -> {
					if (method.getName().equals("ping")) {
						stub.pingCount.incrementAndGet();
						return redisFuture(stub.pingFuture);
					}
					throw new UnsupportedOperationException("unexpected call " + method.getName());
				});
		return (StatefulRedisClusterConnection<byte[], byte[]>) Proxy.newProxyInstance(
				LettuceRedisHealthCheckerTests.class.getClassLoader(),
				new Class<?>[] { StatefulRedisClusterConnection.class },
				clusterConnectionHandler(async, stub, partitions));
	}

	private static java.lang.reflect.InvocationHandler clusterConnectionHandler(Object async, ProbeStub stub,
			Partitions partitions) {
		return (proxy, method, args) -> {
			if (method.getName().equals("getPartitions")) {
				if (stub.partitionsFailure != null) {
					throw stub.partitionsFailure;
				}
				return partitions;
			}
			return connectionHandler(async, null).invoke(proxy, method, args);
		};
	}

	private static java.lang.reflect.InvocationHandler connectionHandler(Object async, Object sync) {
		return (proxy, method, args) -> {
			switch (method.getName()) {
				case "async":
					return async;
				case "sync":
					return sync;
				case "isOpen":
					return true;
				case "close":
					return null;
				case "getTimeout":
					return Duration.ofSeconds(5);
				case "setTimeout":
					return null;
				default:
					throw new UnsupportedOperationException("unexpected call " + method.getName());
			}
		};
	}

	private static RedisFuture<String> redisFuture(CompletableFuture<String> delegate) {
		return (RedisFuture<String>) Proxy.newProxyInstance(LettuceRedisHealthCheckerTests.class.getClassLoader(),
				new Class<?>[] { RedisFuture.class }, (proxy, method, args) -> {
					if (method.getName().equals("get")) {
						if (args == null || args.length == 0) {
							return delegate.get();
						}
						return delegate.get((Long) args[0], (TimeUnit) args[1]);
					}
					if (method.getName().equals("isDone")) {
						return delegate.isDone();
					}
					throw new UnsupportedOperationException("unexpected call " + method.getName());
				});
	}

	private static EasyRedisConnectionFactory factory(RedisMode mode, StatefulConnection<byte[], byte[]> connection) {
		return new EasyRedisConnectionFactory() {
			@Override
			public String getInstanceName() {
				return "test";
			}

			@Override
			public RedisMode getMode() {
				return mode;
			}

			@Override
			@SuppressWarnings("unchecked")
			public StatefulConnection<byte[], byte[]> getConnection() {
				return connection;
			}

			@Override
			public StatefulConnection<byte[], byte[]> getReadConnection() {
				return connection;
			}

			@Override
			public StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
				throw new UnsupportedOperationException();
			}

			@Override
			public BlockingCommandPool getBlockingCommandPool() {
				throw new UnsupportedOperationException();
			}

			@Override
			public BlockingCommandPool getPipelinePool() {
				throw new UnsupportedOperationException();
			}

			@Override
			public void validate() {
			}

			@Override
			public void close() {
			}
		};
	}

}

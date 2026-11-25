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
package io.github.easyredis.core.ops;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.models.partitions.Partitions;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode.NodeFlag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.admin.ScanRequest;
import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.StaleScanCursorException;
import io.github.easyredis.core.exception.TopologyNotLoadedException;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scan.CompositeScanCursor;
import io.github.easyredis.core.scan.NodeCursor;
import io.github.easyredis.core.scan.ScanManager;
import io.github.easyredis.core.scan.ScanSession;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link LettuceScanOps}: logical-key decoding, match-pattern encoding, cluster
 * fan-out over masters, epoch computation and cursor resume.
 */
class LettuceScanOpsTests {

	private static final String INSTANCE = "test";

	private ScanManager scanManager;

	private WorkScopeManager scopeManager;

	@AfterEach
	void tearDown() {
		if (this.scanManager != null) {
			this.scanManager.close();
		}
		if (this.scopeManager != null) {
			this.scopeManager.stopAccepting();
		}
	}

	private static KeyScanCursor<byte[]> batch(String nextCursor, String... keys) {
		KeyScanCursor<byte[]> cursor = new KeyScanCursor<byte[]>() {
			@Override
			public List<byte[]> getKeys() {
				List<byte[]> list = new ArrayList<>();
				for (String key : keys) {
					list.add(OpsTestSupport.bytes(key));
				}
				return list;
			}
		};
		cursor.setCursor(nextCursor);
		cursor.setFinished("0".equals(nextCursor));
		return cursor;
	}

	private static RedisClusterNode master(String nodeId, Integer... slots) {
		RedisClusterNode node = new RedisClusterNode();
		node.setNodeId(nodeId);
		node.setSlots(Arrays.asList(slots));
		node.setFlags(EnumSet.of(NodeFlag.MASTER));
		return node;
	}

	/** Records (nodeId, cursor, renderedArgs) per fetched batch and answers per node. */
	private static final class ScanStub {

		final Map<String, List<KeyScanCursor<byte[]>>> batchesByNode = new ConcurrentHashMap<>();

		final List<String> fetchedNodes = new CopyOnWriteArrayList<>();

		final List<String> renderedArgs = new CopyOnWriteArrayList<>();

		synchronized KeyScanCursor<byte[]> fetch(String nodeId, String cursor, ScanArgs args) {
			this.fetchedNodes.add(nodeId);
			this.renderedArgs.add(render(args));
			List<KeyScanCursor<byte[]>> batches = this.batchesByNode.get(nodeId);
			if (batches == null || batches.isEmpty()) {
				return batch("0");
			}
			return batches.remove(0);
		}

		private static String render(ScanArgs args) {
			io.lettuce.core.codec.ByteArrayCodec codec = io.lettuce.core.codec.ByteArrayCodec.INSTANCE;
			io.lettuce.core.protocol.CommandArgs<byte[], byte[]> rendered = new io.lettuce.core.protocol.CommandArgs<>(
					codec);
			args.build(rendered);
			return rendered.toString();
		}

	}

	@SuppressWarnings("unchecked")
	private StatefulRedisConnection<byte[], byte[]> nodeConnection(ScanStub stub, String nodeId) {
		Object sync = Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { io.lettuce.core.api.sync.RedisCommands.class }, (target, method, args) -> {
					if (method.getName().equals("scan")) {
						return stub.fetch(nodeId, ((ScanCursor) args[0]).getCursor(), (ScanArgs) args[1]);
					}
					throw new UnsupportedOperationException("unexpected call " + method.getName());
				});
		return (StatefulRedisConnection<byte[], byte[]>) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { StatefulRedisConnection.class }, (target, method, args) -> {
					switch (method.getName()) {
						case "sync":
							return sync;
						case "isOpen":
							return true;
						case "close":
							return null;
						case "closeAsync":
							return CompletableFuture.completedFuture(null);
						case "getTimeout":
							return Duration.ofSeconds(60);
						case "setTimeout":
							return null;
						default:
							throw new UnsupportedOperationException("unexpected call " + method.getName());
					}
				});
	}

	private final Map<String, StatefulRedisConnection<byte[], byte[]>> nodeConnections = new ConcurrentHashMap<>();

	@SuppressWarnings("unchecked")
	private StatefulRedisClusterConnection<byte[], byte[]> clusterConnection(ScanStub stub, Partitions partitions) {
		return clusterConnection(stub, () -> partitions);
	}

	@SuppressWarnings("unchecked")
	private StatefulRedisClusterConnection<byte[], byte[]> clusterConnection(ScanStub stub,
			Supplier<Partitions> partitions) {
		Object sync = Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { io.lettuce.core.cluster.api.sync.RedisClusterCommands.class },
				(target, method, args) -> {
					throw new UnsupportedOperationException("cluster-wide sync not expected: " + method.getName());
				});
		return (StatefulRedisClusterConnection<byte[], byte[]>) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { StatefulRedisClusterConnection.class }, (target, method, args) -> {
					switch (method.getName()) {
						case "getPartitions":
							return partitions.get();
						case "getConnection":
							return this.nodeConnections.computeIfAbsent((String) args[0],
									id -> nodeConnection(stub, id));
						case "sync":
							return sync;
						case "isOpen":
							return true;
						case "close":
							return null;
						case "closeAsync":
							return CompletableFuture.completedFuture(null);
						case "getTimeout":
							return Duration.ofSeconds(60);
						case "setTimeout":
							return null;
						default:
							throw new UnsupportedOperationException("unexpected call " + method.getName());
					}
				});
	}

	private EasyRedisConnectionFactory factory(RedisMode mode, StatefulConnection<byte[], byte[]> connection) {
		this.scopeManager = new WorkScopeManager(INSTANCE);
		return new EasyRedisConnectionFactory() {
			@Override
			public String getInstanceName() {
				return INSTANCE;
			}

			@Override
			public RedisMode getMode() {
				return mode;
			}

			@Override
			public StatefulConnection<byte[], byte[]> getConnection() {
				return connection;
			}

			@Override
			public StatefulConnection<byte[], byte[]> getReadConnection() {
				return connection;
			}

			@Override
			public io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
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

	private LettuceScanOps newOps(RedisMode mode, StatefulConnection<byte[], byte[]> connection) {
		EasyRedisConnectionFactory factory = factory(mode, connection);
		BackpressureGuard backpressure = new BackpressureGuard(CapacitySettings.defaults(), INSTANCE);
		LettuceCommandExecutor executor = new LettuceCommandExecutor(factory, backpressure, this.scopeManager,
				RetrySettings.defaults(), Duration.ofSeconds(5));
		this.scanManager = new ScanManager(INSTANCE);
		return new LettuceScanOps(factory, OpsTestSupport.codec(), executor, this.scanManager);
	}

	private static List<String> drain(ScanSession session) {
		List<String> keys = new ArrayList<>();
		while (session.hasNext()) {
			keys.add(OpsTestSupport.string(session.next()));
		}
		return keys;
	}

	@Test
	void standaloneScanDecodesKeysAndEncodesTheMatchPattern() {
		ScanStub stub = new ScanStub();
		stub.batchesByNode.put("standalone",
				new ArrayList<>(Arrays.asList(batch("5", "app:user:1", "app:user:2"), batch("0", "app:user:3"))));
		LettuceScanOps ops = newOps(RedisMode.STANDALONE, nodeConnection(stub, "standalone"));

		ScanSession session = ops.scan(ScanRequest.builder().match("user:*").count(50).build());
		List<String> keys = drain(session);

		assertThat(keys).containsExactly("user:1", "user:2", "user:3");
		assertThat(stub.renderedArgs.get(0)).contains("MATCH", "app:user:*", "COUNT", "50");
	}

	@Test
	void clusterScanFansOutOverMastersOnlyAndTracksTheEpoch() {
		ScanStub stub = new ScanStub();
		stub.batchesByNode.put("node-a", new ArrayList<>(Arrays.asList(batch("0", "app:k1"))));
		stub.batchesByNode.put("node-b", new ArrayList<>(Arrays.asList(batch("0", "app:k2"))));
		Partitions partitions = new Partitions();
		partitions.addPartition(master("node-a", 0, 1, 2));
		RedisClusterNode replica = new RedisClusterNode();
		replica.setNodeId("node-c");
		replica.setFlags(EnumSet.of(NodeFlag.REPLICA));
		partitions.addPartition(replica);
		partitions.addPartition(master("node-b", 3, 4));
		partitions.updateCache();
		LettuceScanOps ops = newOps(RedisMode.CLUSTER, clusterConnection(stub, partitions));

		ScanSession session = ops.scan(ScanRequest.builder().build());
		List<String> keys = drain(session);

		assertThat(keys).containsExactly("k1", "k2");
		assertThat(stub.fetchedNodes).containsExactly("node-a", "node-b");
		assertThat(session.cursor().getTopologyEpoch()).isNotZero();
	}

	@Test
	void topologyChangeChangesTheEpoch() {
		ScanStub stub = new ScanStub();
		Partitions before = new Partitions();
		before.addPartition(master("node-a", 0, 1));
		before.updateCache();
		LettuceScanOps ops = newOps(RedisMode.CLUSTER, clusterConnection(stub, before));
		long epochBefore = ops.scan(ScanRequest.builder().build()).cursor().getTopologyEpoch();

		Partitions after = new Partitions();
		after.addPartition(master("node-a", 0));
		after.addPartition(master("node-b", 1));
		after.updateCache();
		// swap the partitions the connection reports
		LettuceScanOps ops2 = newOps(RedisMode.CLUSTER, clusterConnection(stub, after));
		long epochAfter = ops2.scan(ScanRequest.builder().build()).cursor().getTopologyEpoch();

		assertThat(epochBefore).isNotEqualTo(epochAfter);
	}

	@Test
	void resumeContinuesFromTheSnapshotCursor() {
		ScanStub stub = new ScanStub();
		stub.batchesByNode.put("standalone", new ArrayList<>(Arrays.asList(batch("7", "app:k1"))));
		LettuceScanOps ops = newOps(RedisMode.STANDALONE, nodeConnection(stub, "standalone"));

		ScanSession first = ops.scan(ScanRequest.builder().build());
		assertThat(first.hasNext()).isTrue();
		assertThat(OpsTestSupport.string(first.next())).isEqualTo("k1");
		CompositeScanCursor snapshot = first.cursor();
		first.close();

		stub.batchesByNode.computeIfAbsent("standalone", id -> new ArrayList<>()).add(batch("0", "app:k2"));
		ScanSession resumed = ops.resume(snapshot);
		assertThat(drain(resumed)).containsExactly("k2");
		assertThat(stub.fetchedNodes).hasSize(2);
	}

	@Test
	void invalidateEpochKillsSessionsPinnedToIt() {
		ScanStub stub = new ScanStub();
		stub.batchesByNode.put("standalone", new ArrayList<>(Arrays.asList(batch("7", "app:k1"))));
		LettuceScanOps ops = newOps(RedisMode.STANDALONE, nodeConnection(stub, "standalone"));

		ScanSession session = ops.scan(ScanRequest.builder().build());
		CompositeScanCursor cursor = session.cursor();
		ops.invalidateEpoch(cursor.getTopologyEpoch());

		assertThat(ops.activeSessions()).isEqualTo(1);
		org.assertj.core.api.Assertions.assertThatThrownBy(session::hasNext)
			.isInstanceOf(io.github.easyredis.core.exception.ScanCursorInvalidatedException.class);
	}

	private static Partitions partitionsOf(RedisClusterNode... nodes) {
		Partitions partitions = new Partitions();
		for (RedisClusterNode node : nodes) {
			partitions.addPartition(node);
		}
		partitions.updateCache();
		return partitions;
	}

	@Test
	void reshardWithSameNodeIdsChangesEpochAndKillsOpenSession() {
		ScanStub stub = new ScanStub();
		AtomicReference<Partitions> current = new AtomicReference<>(
				partitionsOf(master("node-a", 0, 1, 2), master("node-b", 3, 4)));
		LettuceScanOps ops = newOps(RedisMode.CLUSTER, clusterConnection(stub, current::get));

		ScanSession session = ops.scan(ScanRequest.builder().build());
		CompositeScanCursor snapshot = session.cursor();
		long epochBefore = snapshot.getTopologyEpoch();

		// reshard with an unchanged node set: slot 2 migrates from node-a to node-b
		current.set(partitionsOf(master("node-a", 0, 1), master("node-b", 2, 3, 4)));

		org.assertj.core.api.Assertions.assertThatThrownBy(session::hasNext)
			.isInstanceOf(StaleScanCursorException.class)
			.hasMessageContaining("restart the scan");
		session.close();

		// the superseded epoch is remembered: resuming its snapshot fails fast too
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> ops.resume(snapshot))
			.isInstanceOf(StaleScanCursorException.class);

		ScanSession fresh = ops.scan(ScanRequest.builder().build());
		assertThat(fresh.cursor().getTopologyEpoch()).isNotEqualTo(epochBefore);
		fresh.close();
	}

	@Test
	void resumeAcrossTopologyChangeThrowsStaleCursor() {
		ScanStub stub = new ScanStub();
		AtomicReference<Partitions> current = new AtomicReference<>(partitionsOf(master("node-a", 0, 1)));
		LettuceScanOps ops = newOps(RedisMode.CLUSTER, clusterConnection(stub, current::get));

		ScanSession first = ops.scan(ScanRequest.builder().build());
		CompositeScanCursor snapshot = first.cursor();
		first.close();

		current.set(partitionsOf(master("node-a", 0), master("node-b", 1)));

		org.assertj.core.api.Assertions.assertThatThrownBy(() -> ops.resume(snapshot))
			.isInstanceOf(StaleScanCursorException.class)
			.hasMessageContaining("restart the scan");
	}

	@Test
	void emptyTopologyFailsWithTypedRetryableException() {
		ScanStub stub = new ScanStub();
		LettuceScanOps ops = newOps(RedisMode.CLUSTER, clusterConnection(stub, () -> partitionsOf()));

		org.assertj.core.api.Assertions.assertThatThrownBy(() -> ops.scan(ScanRequest.builder().build()))
			.isInstanceOf(TopologyNotLoadedException.class)
			.hasMessageContaining("retry");

		CompositeScanCursor snapshot = new CompositeScanCursor(5L,
				Collections.singletonList(new NodeCursor("node-a", Arrays.asList(0))));
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> ops.resume(snapshot))
			.isInstanceOf(TopologyNotLoadedException.class);
	}

}

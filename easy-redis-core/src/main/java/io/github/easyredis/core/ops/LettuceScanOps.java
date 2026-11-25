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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode.NodeFlag;

import io.github.easyredis.core.admin.ScanRequest;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.StaleScanCursorException;
import io.github.easyredis.core.exception.TopologyNotLoadedException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.retry.RetryMatrix;
import io.github.easyredis.core.scan.CompositeScanCursor;
import io.github.easyredis.core.scan.NodeCursor;
import io.github.easyredis.core.scan.ScanManager;
import io.github.easyredis.core.scan.ScanSession;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Lettuce-backed {@link ScanOps}. Non-cluster modes scan a single pseudo node; a cluster
 * scans masters sequentially through a {@link CompositeScanCursor}. Every batch runs
 * through the shared executor (backpressure permit, work-scope admission, retry matrix)
 * and keys are decoded back to logical keys before they reach the caller.
 *
 * @author Easy Redis contributors
 */
final class LettuceScanOps implements ScanOps {

	/**
	 * Rough per-batch in-flight estimate for the backpressure guard.
	 */
	private static final long ESTIMATED_BATCH_BYTES = 16L * 1024;

	private final String instanceName;

	private final RedisMode mode;

	private final EasyRedisConnectionFactory factory;

	private final KeyCodec keyCodec;

	private final LettuceCommandExecutor executor;

	private final ScanManager scanManager;

	LettuceScanOps(EasyRedisConnectionFactory factory, KeyCodec keyCodec, LettuceCommandExecutor executor,
			ScanManager scanManager) {
		this.factory = factory;
		this.instanceName = factory.getInstanceName();
		this.mode = factory.getMode();
		this.keyCodec = keyCodec;
		this.executor = executor;
		this.scanManager = scanManager;
	}

	@Override
	public ScanSession scan(ScanRequest request) {
		if (request == null) {
			throw new IllegalArgumentException("request must not be null");
		}
		ScanArgs args = scanArgs(request);
		CompositeScanCursor cursor = initialCursor();
		return this.scanManager.open(cursor, fetcher(cursor.getTopologyEpoch()), args);
	}

	@Override
	public ScanSession resume(CompositeScanCursor cursor) {
		if (cursor == null) {
			throw new IllegalArgumentException("cursor must not be null");
		}
		verifyResumeEpoch(cursor.getTopologyEpoch());
		return this.scanManager.resume(cursor, fetcher(cursor.getTopologyEpoch()));
	}

	@Override
	public void invalidateEpoch(long supersededEpoch) {
		this.scanManager.invalidateEpoch(supersededEpoch);
	}

	@Override
	public int activeSessions() {
		return this.scanManager.activeSessions();
	}

	private ScanArgs scanArgs(ScanRequest request) {
		ScanArgs args;
		String match = request.getMatchPattern();
		if (match != null && !match.isEmpty()) {
			args = ScanArgs.Builder.matches(this.keyCodec.encodePattern(match));
		}
		else {
			args = ScanArgs.Builder.limit(request.getCount());
		}
		return args.limit(request.getCount());
	}

	private CompositeScanCursor initialCursor() {
		if (this.mode != RedisMode.CLUSTER) {
			NodeCursor node = new NodeCursor(this.mode.propertyId(), Collections.emptyList());
			return new CompositeScanCursor(0L, Collections.singletonList(node));
		}
		List<NodeCursor> masters = masterCursors();
		if (masters.isEmpty()) {
			throw new TopologyNotLoadedException(this.instanceName,
					"cluster topology not loaded yet; retry the scan once the refresh completes");
		}
		return new CompositeScanCursor(topologyEpoch(masters), masters);
	}

	/**
	 * Master cursors of the current cluster topology, sorted by node id for a stable
	 * fingerprint.
	 */
	private List<NodeCursor> masterCursors() {
		List<NodeCursor> masters = new ArrayList<>();
		StatefulRedisClusterConnection<byte[], byte[]> connection = clusterConnection();
		for (RedisClusterNode node : connection.getPartitions()) {
			if (node.is(NodeFlag.MASTER)) {
				masters.add(new NodeCursor(node.getNodeId(), new ArrayList<>(node.getSlots())));
			}
		}
		masters.sort((a, b) -> a.getNodeId().compareTo(b.getNodeId()));
		return masters;
	}

	/**
	 * Reject resuming a cursor whose pinned topology epoch was explicitly invalidated or
	 * no longer matches the current cluster topology; splicing two generations of cursors
	 * would silently skip or duplicate resharded keyspace.
	 */
	private void verifyResumeEpoch(long pinnedEpoch) {
		if (this.scanManager.isEpochInvalidated(pinnedEpoch)) {
			throw new StaleScanCursorException(this.instanceName, "scan cursor pins topology epoch " + pinnedEpoch
					+ " which was invalidated by a cluster topology change; restart the scan with a fresh cursor");
		}
		if (this.mode == RedisMode.CLUSTER) {
			List<NodeCursor> masters = masterCursors();
			if (masters.isEmpty()) {
				throw new TopologyNotLoadedException(this.instanceName,
						"cluster topology not loaded yet; retry the resume once the refresh completes");
			}
			if (topologyEpoch(masters) != pinnedEpoch) {
				this.scanManager.invalidateEpoch(pinnedEpoch);
				throw new StaleScanCursorException(this.instanceName,
						"cluster topology changed since the scan cursor was created; restart the scan with a fresh cursor");
			}
		}
	}

	/**
	 * Deterministic fingerprint of the master layout, covering both node ids and their
	 * slot assignments so that a reshard with an unchanged node set still changes the
	 * epoch. A topology change (failover, reshard) yields a different epoch; the scan
	 * manager invalidates sessions pinned to the superseded epoch so they fail fast
	 * instead of skipping keyspace.
	 */
	private static long topologyEpoch(List<NodeCursor> masters) {
		long hash = 1125899906842597L;
		for (NodeCursor node : masters) {
			hash = 31 * hash + node.getNodeId().hashCode();
			List<Integer> slots = new ArrayList<>(node.getSlots());
			Collections.sort(slots);
			for (Integer slot : slots) {
				hash = 31 * hash + slot;
			}
		}
		return hash;
	}

	private ScanSession.NodeBatchFetcher fetcher(long pinnedEpoch) {
		return (nodeId, cursor, args) -> {
			verifyFetchEpoch(pinnedEpoch);
			return this.executor.execute("scan", RetryMatrix.CommandCategory.PLAIN_READ, true, ESTIMATED_BATCH_BYTES,
					connection -> decodeBatch(fetchBatch(connection, nodeId, cursor, args)));
		};
	}

	/**
	 * Re-verify the cluster topology fingerprint on every batch so an open session fails
	 * fast with {@link StaleScanCursorException} on the first interaction after a
	 * topology change, instead of silently continuing over a different master layout.
	 */
	private void verifyFetchEpoch(long pinnedEpoch) {
		if (this.mode != RedisMode.CLUSTER) {
			return;
		}
		List<NodeCursor> masters = masterCursors();
		if (masters.isEmpty()) {
			throw new TopologyNotLoadedException(this.instanceName,
					"cluster topology not loaded yet; retry the scan once the refresh completes");
		}
		if (topologyEpoch(masters) != pinnedEpoch) {
			this.scanManager.invalidateEpoch(pinnedEpoch);
			throw new StaleScanCursorException(this.instanceName,
					"cluster topology changed during the scan; restart the scan with a fresh cursor");
		}
	}

	private KeyScanCursor<byte[]> fetchBatch(StatefulConnection<byte[], byte[]> connection, String nodeId,
			String cursor, ScanArgs args) {
		if (this.mode == RedisMode.CLUSTER) {
			return clusterConnection().getConnection(nodeId).sync().scan(ScanCursor.of(cursor), args);
		}
		return OpsSupport.syncCommands(connection).scan(ScanCursor.of(cursor), args);
	}

	private KeyScanCursor<byte[]> decodeBatch(KeyScanCursor<byte[]> batch) {
		List<byte[]> keys = batch.getKeys();
		if (keys == null || keys.isEmpty()) {
			return batch;
		}
		List<byte[]> decoded = new ArrayList<>(keys.size());
		for (byte[] key : keys) {
			decoded.add(this.keyCodec.decode(key).getBytes(StandardCharsets.UTF_8));
		}
		KeyScanCursor<byte[]> translated = new KeyScanCursor<byte[]>() {
			@Override
			public List<byte[]> getKeys() {
				return decoded;
			}
		};
		translated.setCursor(batch.getCursor());
		translated.setFinished(batch.isFinished());
		return translated;
	}

	@SuppressWarnings("unchecked")
	private StatefulRedisClusterConnection<byte[], byte[]> clusterConnection() {
		return (StatefulRedisClusterConnection<byte[], byte[]>) this.factory.getConnection();
	}

}

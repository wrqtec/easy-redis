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
package io.github.easyredis.core.scan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;

import io.github.easyredis.core.exception.ScanCursorInvalidatedException;
import io.github.easyredis.core.exception.StaleScanCursorException;

/**
 * Iterator over a cluster-wide keyspace backed by a {@link CompositeScanCursor}. Scans
 * master nodes sequentially; every interaction enforces the manager's idle and absolute
 * lifetimes and fails fast with {@link ScanCursorInvalidatedException} once invalidated.
 * Closing early deregisters the session from its manager.
 *
 * @author Easy Redis contributors
 */
public final class ScanSession implements Iterator<byte[]>, AutoCloseable {

	/**
	 * Fetches one SCAN batch from a specific master node.
	 */
	@FunctionalInterface
	public interface NodeBatchFetcher {

		/**
		 * Fetch the next batch.
		 * @param nodeId the master node id
		 * @param cursor the node-local cursor
		 * @param args the scan arguments (MATCH/COUNT)
		 * @return the node-local scan cursor carrying the batch
		 */
		KeyScanCursor<byte[]> fetch(String nodeId, String cursor, ScanArgs args);

	}

	private final ScanManager manager;

	private CompositeScanCursor cursor;

	private final NodeBatchFetcher fetcher;

	private final ScanArgs args;

	private final long openedNanos = System.nanoTime();

	private final Deque<byte[]> buffer = new ArrayDeque<>();

	private final List<Runnable> closeCallbacks = new ArrayList<>();

	private long lastAccessNanos = System.nanoTime();

	private int nodeIndex;

	private ScanCursorInvalidatedException invalidated;

	private boolean closed;

	ScanSession(ScanManager manager, CompositeScanCursor cursor, NodeBatchFetcher fetcher) {
		this(manager, cursor, fetcher, ScanArgs.Builder.limit(ScanBatchDefaults.DEFAULT_BATCH_HINT));
	}

	ScanSession(ScanManager manager, CompositeScanCursor cursor, NodeBatchFetcher fetcher, ScanArgs args) {
		this.manager = manager;
		this.cursor = cursor;
		this.fetcher = fetcher;
		this.args = (args != null) ? args : ScanArgs.Builder.limit(ScanBatchDefaults.DEFAULT_BATCH_HINT);
	}

	@Override
	public boolean hasNext() {
		if (this.closed) {
			return false;
		}
		checkUsable();
		while (this.buffer.isEmpty()) {
			NodeCursor node = currentNode();
			if (node == null) {
				return false;
			}
			KeyScanCursor<byte[]> batch;
			try {
				batch = this.fetcher.fetch(node.getNodeId(), node.getCursor(), this.args);
			}
			catch (StaleScanCursorException ex) {
				invalidate("cluster topology changed; restart the scan with a fresh cursor");
				throw ex;
			}
			catch (RuntimeException ex) {
				invalidate("scan batch failed on node " + node.getNodeId() + ": " + ex.getClass().getSimpleName());
				throw this.invalidated;
			}
			this.lastAccessNanos = System.nanoTime();
			node.advance(batch.getCursor());
			List<byte[]> keys = batch.getKeys();
			if (keys != null) {
				this.buffer.addAll(keys);
			}
		}
		return true;
	}

	private NodeCursor currentNode() {
		List<NodeCursor> nodes = this.cursor.getNodes();
		while (this.nodeIndex < nodes.size() && nodes.get(this.nodeIndex).isFinished()) {
			this.nodeIndex++;
		}
		return (this.nodeIndex < nodes.size()) ? nodes.get(this.nodeIndex) : null;
	}

	@Override
	public byte[] next() {
		if (!hasNext()) {
			throw new NoSuchElementException("scan session is exhausted");
		}
		return this.buffer.poll();
	}

	/**
	 * Bind this session and all subsequent cursor snapshots to its routing generation.
	 * @param generation non-negative generation identifier
	 */
	public synchronized void bindClientGeneration(long generation) {
		this.cursor = this.cursor.withClientGeneration(generation);
	}

	/**
	 * Snapshot of the current composite cursor, suitable for resuming through
	 * {@link ScanManager#resume(CompositeScanCursor, NodeBatchFetcher)}.
	 * @return the cursor snapshot
	 */
	public CompositeScanCursor cursor() {
		checkUsable();
		return this.cursor.copy();
	}

	long getTopologyEpoch() {
		return this.cursor.getTopologyEpoch();
	}

	/**
	 * Invalidate this session and require a fresh scan. Used by bounded resource
	 * lifecycles such as client generation retirement.
	 * @param reason safe diagnostic reason exposed to the caller
	 */
	public synchronized void invalidate(String reason) {
		if (this.invalidated == null) {
			this.invalidated = new ScanCursorInvalidatedException(this.manager.getInstanceName(), reason);
		}
	}

	private void checkUsable() {
		if (this.invalidated != null) {
			throw this.invalidated;
		}
		this.manager.checkUsable(this, this.lastAccessNanos, this.openedNanos);
		if (this.invalidated != null) {
			throw this.invalidated;
		}
	}

	/**
	 * Register infrastructure cleanup tied to this session's close. The callback runs
	 * immediately when the session is already closed.
	 * @param callback cleanup callback
	 */
	public void onClose(Runnable callback) {
		synchronized (this) {
			if (!this.closed) {
				this.closeCallbacks.add(callback);
				return;
			}
		}
		callback.run();
	}

	/**
	 * Deregister the session from its manager. Idempotent; an already-exhausted session
	 * does not need an explicit close.
	 */
	@Override
	public void close() {
		List<Runnable> callbacks;
		synchronized (this) {
			if (this.closed) {
				return;
			}
			this.closed = true;
			this.buffer.clear();
			callbacks = new ArrayList<>(this.closeCallbacks);
			this.closeCallbacks.clear();
		}
		this.manager.deregister(this);
		for (Runnable callback : callbacks) {
			callback.run();
		}
	}

	/**
	 * Shared scan batch defaults.
	 */
	static final class ScanBatchDefaults {

		static final int DEFAULT_BATCH_HINT = 100;

		private ScanBatchDefaults() {
		}

	}

}

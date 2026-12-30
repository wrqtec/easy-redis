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

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.cluster.SlotHash;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.models.partitions.Partitions;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;

import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.exception.QueueFullException;
import io.github.easyredis.core.metrics.CommandOutcome;
import io.github.easyredis.core.scope.CommandContext;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.scope.WorkToken;
import io.github.easyredis.core.transport.BlockingCommandPool.PooledConnection;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Lettuce-backed pipeline batch on an exclusively borrowed connection with auto-flush
 * disabled. Owned by {@link EasyRedisClient#pipeline(PipelineCallback) pipeline}: the
 * callback receives a constrained {@link PipelineCommands} view, the batch is flushed
 * once with a total deadline, every command resolves to an individual
 * {@link PipelineOutcome}, and the connection returns to the pool only when every command
 * resolved cleanly.
 *
 * @author Easy Redis contributors
 */
final class LettuceRedisPipeline {

	/**
	 * Fallback routing label when neither the cluster topology nor the instance-level
	 * node label identifies a node.
	 */
	static final String UNKNOWN_NODE = "unknown";

	private final String instanceName;

	private final String nodeLabel;

	private final WorkScopeManager scopeManager;

	private final CapacitySettings capacity;

	private final LettuceCommandExecutor executor;

	private final PooledConnection pooled;

	private final StatefulConnection<byte[], byte[]> connection;

	private final RedisAsyncCommands<byte[], byte[]> async;

	private final List<Entry<?>> entries = new ArrayList<>();

	private final ScopeAdmission admission;

	private long queuedBytes;

	private State state = State.OPEN;

	private enum State {

		OPEN, EXECUTED, CLOSED

	}

	LettuceRedisPipeline(EasyRedisConnectionFactory factory, WorkScopeManager scopeManager, CapacitySettings capacity,
			Duration borrowWait, String nodeLabel, LettuceCommandExecutor executor) {
		this.instanceName = factory.getInstanceName();
		this.nodeLabel = nodeLabel;
		this.scopeManager = scopeManager;
		this.capacity = capacity;
		this.executor = executor;
		this.admission = admit(scopeManager);
		boolean admissionHeld = true;
		try {
			this.pooled = factory.getPipelinePool().acquire(borrowWait);
			this.connection = this.pooled.connection();
			this.connection.setAutoFlushCommands(false);
			this.async = OpsSupport.asyncCommands(this.connection);
			admissionHeld = false;
		}
		finally {
			if (admissionHeld) {
				this.admission.release();
			}
		}
	}

	/**
	 * Buffer one command against the exclusive connection.
	 * @param operation short constant label (no key material)
	 * @param estimatedBytes estimated payload size charged against the byte budget
	 * @param keys the encoded keys touched by the command (may be empty), used to record
	 * the routing node of the entry
	 * @param command the command against the async API of the exclusive connection
	 * @param <T> value type
	 * @return the handle identifying this command in the {@link PipelineResult}
	 */
	synchronized <T> PipelineHandle enqueue(String operation, long estimatedBytes, byte[][] keys,
			Function<RedisAsyncCommands<byte[], byte[]>, CompletionStage<T>> command) {
		if (this.state != State.OPEN) {
			throw new IllegalStateException("pipeline for instance '" + this.instanceName + "' is already "
					+ this.state.name().toLowerCase() + "; create a new batch");
		}
		if (this.entries.size() >= this.capacity.getMaxPipelineCommands()) {
			throw new QueueFullException(this.instanceName, "pipeline command budget of "
					+ this.capacity.getMaxPipelineCommands() + " is exhausted; split the batch");
		}
		if (estimatedBytes < 0 || this.queuedBytes + estimatedBytes > this.capacity.getMaxPipelineBytes()) {
			throw new QueueFullException(this.instanceName, "pipeline byte budget of "
					+ this.capacity.getMaxPipelineBytes() + " is exhausted; split the batch");
		}
		CompletionStage<T> stage = command.apply(this.async);
		Entry<T> entry = new Entry<>(this.entries.size(), operation, stage, resolveNode(keys));
		this.entries.add(entry);
		this.queuedBytes += estimatedBytes;
		return entry;
	}

	/**
	 * Flush the batch once and resolve every entry within the configured pipeline
	 * deadline. The connection is returned to the pool only when every entry resolved
	 * cleanly; otherwise it is discarded.
	 * @return the per-command outcomes
	 */
	PipelineResult execute() {
		return execute(this.capacity.getPipelineDeadline());
	}

	synchronized PipelineResult execute(Duration deadline) {
		if (this.state == State.CLOSED) {
			throw new IllegalStateException("pipeline for instance '" + this.instanceName + "' is closed");
		}
		if (this.state == State.EXECUTED) {
			throw new IllegalStateException("pipeline for instance '" + this.instanceName + "' was already executed");
		}
		if (deadline == null || deadline.isZero() || deadline.isNegative()) {
			throw new IllegalArgumentException("deadline must be a positive duration");
		}
		this.state = State.EXECUTED;
		boolean clean = false;
		long startNanos = System.nanoTime();
		try {
			this.connection.flushCommands();
			clean = awaitAll(deadline);
		}
		catch (RuntimeException ex) {
			markUnresolved(ex);
			clean = false;
		}
		finally {
			release(clean);
		}
		PipelineResult result = new DefaultPipelineResult(new ArrayList<>(this.entries));
		this.executor.recordBatch("pipeline", batchOutcome(), startNanos);
		return result;
	}

	/**
	 * Abort the batch without flushing: every buffered entry resolves
	 * {@link PipelineOutcome#NOT_SENT NOT_SENT} (provably never sent, safe to replay) and
	 * the connection is released — reused only when nothing was ever buffered.
	 */
	synchronized void close() {
		if (this.state != State.OPEN) {
			// after EXECUTED the connection was already released by execute()
			return;
		}
		this.state = State.CLOSED;
		// never flushed: provably not sent, safe to replay
		boolean reusable = this.entries.isEmpty();
		for (Entry<?> entry : this.entries) {
			entry.resolve(PipelineOutcome.NOT_SENT, null, null);
		}
		release(reusable);
	}

	/**
	 * Best-effort routing label for one entry: the cluster node id owning the first key's
	 * hash slot, otherwise the instance-level node label (the standalone/sentinel
	 * target), otherwise {@link #UNKNOWN_NODE UNKNOWN_NODE}.
	 * @param keys the encoded keys of the command, may be empty
	 * @return the routing label, never {@code null}
	 */
	private String resolveNode(byte[][] keys) {
		try {
			if (this.connection instanceof StatefulRedisClusterConnection && keys.length > 0) {
				int slot = SlotHash.getSlot(keys[0]);
				Partitions partitions = ((StatefulRedisClusterConnection<byte[], byte[]>) this.connection)
					.getPartitions();
				if (partitions != null) {
					for (RedisClusterNode node : partitions) {
						List<Integer> slots = node.getSlots();
						String nodeId = node.getNodeId();
						if (slots != null && slots.contains(slot) && nodeId != null && !nodeId.isEmpty()) {
							return nodeId;
						}
					}
				}
			}
			return (this.nodeLabel != null) ? this.nodeLabel : UNKNOWN_NODE;
		}
		catch (RuntimeException ex) {
			return UNKNOWN_NODE;
		}
	}

	/**
	 * Map the per-entry outcomes to one batch-level outcome:
	 * {@link CommandOutcome#UNKNOWN UNKNOWN} when any entry is unknown,
	 * {@link CommandOutcome#FAILURE FAILURE} when any entry failed or was never sent,
	 * otherwise {@link CommandOutcome#SUCCESS SUCCESS}.
	 * @return the batch outcome
	 */
	private CommandOutcome batchOutcome() {
		boolean failure = false;
		for (Entry<?> entry : this.entries) {
			if (entry.outcome == PipelineOutcome.UNKNOWN) {
				return CommandOutcome.UNKNOWN;
			}
			if (entry.outcome != PipelineOutcome.SUCCESS) {
				failure = true;
			}
		}
		return failure ? CommandOutcome.FAILURE : CommandOutcome.SUCCESS;
	}

	private boolean awaitAll(Duration deadline) {
		long deadlineNanos = System.nanoTime() + deadline.toNanos();
		boolean allResolved = true;
		for (Entry<?> entry : this.entries) {
			if (entry.isResolved()) {
				continue;
			}
			long remainingNanos = deadlineNanos - System.nanoTime();
			try {
				if (remainingNanos <= 0) {
					throw new TimeoutException();
				}
				Object value = entry.stage.toCompletableFuture().get(remainingNanos, TimeUnit.NANOSECONDS);
				entry.resolve(PipelineOutcome.SUCCESS, value, null);
			}
			catch (TimeoutException ex) {
				// dispatched but completion unobserved before the deadline: unknown
				entry.resolve(PipelineOutcome.UNKNOWN, null, ex);
				allResolved = false;
			}
			catch (ExecutionException ex) {
				entry.resolve(PipelineOutcome.FAILED, null, ex.getCause());
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				entry.resolve(PipelineOutcome.UNKNOWN, null, ex);
				allResolved = false;
			}
		}
		return allResolved;
	}

	private void markUnresolved(RuntimeException flushFailure) {
		for (Entry<?> entry : this.entries) {
			if (!entry.isResolved()) {
				if (entry.stage.toCompletableFuture().isDone()) {
					try {
						Object value = entry.stage.toCompletableFuture().getNow(null);
						entry.resolve(PipelineOutcome.SUCCESS, value, null);
						continue;
					}
					catch (RuntimeException completedExceptionally) {
						entry.resolve(PipelineOutcome.FAILED, null, completedExceptionally);
						continue;
					}
				}
				// flush itself failed: transport state ambiguous for everything pending
				entry.resolve(PipelineOutcome.UNKNOWN, null, flushFailure);
			}
		}
	}

	private void release(boolean reusable) {
		try {
			if (reusable) {
				this.connection.setAutoFlushCommands(true);
			}
		}
		catch (RuntimeException ex) {
			reusable = false;
		}
		finally {
			try {
				this.pooled.release(reusable);
			}
			finally {
				this.admission.release();
			}
		}
	}

	private static ScopeAdmission admit(WorkScopeManager scopeManager) {
		if (CommandContext.current() != null) {
			return () -> {
			};
		}
		EasyRedisWorkScope scope = scopeManager.openScope();
		WorkToken token;
		try {
			token = scope.capture();
		}
		catch (RuntimeException ex) {
			scope.close();
			throw ex;
		}
		return () -> {
			token.close();
			scope.close();
		};
	}

	private interface ScopeAdmission {

		void release();

	}

	private static final class Entry<T> implements PipelineHandle {

		private final int index;

		private final String operation;

		private final CompletionStage<T> stage;

		private final String nodeId;

		private PipelineOutcome outcome;

		private Object value;

		private Throwable error;

		Entry(int index, String operation, CompletionStage<T> stage, String nodeId) {
			this.index = index;
			this.operation = operation;
			this.stage = stage;
			this.nodeId = nodeId;
		}

		@Override
		public int getIndex() {
			return this.index;
		}

		@Override
		public String getOperation() {
			return this.operation;
		}

		boolean isResolved() {
			return this.outcome != null;
		}

		void resolve(PipelineOutcome outcome, Object value, Throwable error) {
			if (!isResolved()) {
				this.outcome = outcome;
				this.value = value;
				this.error = error;
			}
		}

	}

	private static final class DefaultPipelineResult implements PipelineResult {

		private final List<Entry<?>> entries;

		private final Map<String, List<PipelineHandle>> byNode;

		private final int successCount;

		private final boolean fullyResolved;

		DefaultPipelineResult(List<Entry<?>> entries) {
			this.entries = entries;
			int successes = 0;
			boolean resolved = true;
			Map<String, List<PipelineHandle>> groups = new LinkedHashMap<>();
			for (Entry<?> entry : entries) {
				if (entry.outcome == PipelineOutcome.SUCCESS) {
					successes++;
				}
				else if (entry.outcome != PipelineOutcome.FAILED) {
					resolved = false;
				}
				groups.computeIfAbsent(entry.nodeId, node -> new ArrayList<>()).add(entry);
			}
			Map<String, List<PipelineHandle>> immutable = new LinkedHashMap<>();
			for (Map.Entry<String, List<PipelineHandle>> group : groups.entrySet()) {
				immutable.put(group.getKey(), Collections.unmodifiableList(group.getValue()));
			}
			this.byNode = Collections.unmodifiableMap(immutable);
			this.successCount = successes;
			this.fullyResolved = resolved;
		}

		@Override
		public int size() {
			return this.entries.size();
		}

		@Override
		public PipelineOutcome outcome(PipelineHandle handle) {
			return entry(handle).outcome;
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T value(PipelineHandle handle, Class<T> type) {
			Entry<?> entry = entry(handle);
			if (entry.outcome != PipelineOutcome.SUCCESS) {
				throw new IllegalStateException("pipeline command " + entry.index + " (" + entry.operation
						+ ") did not succeed: " + entry.outcome);
			}
			return (T) entry.value;
		}

		@Override
		public Throwable error(PipelineHandle handle) {
			return entry(handle).error;
		}

		@Override
		public String node(PipelineHandle handle) {
			return entry(handle).nodeId;
		}

		@Override
		public Map<String, List<PipelineHandle>> groupByNode() {
			return this.byNode;
		}

		@Override
		public int successCount() {
			return this.successCount;
		}

		@Override
		public boolean isFullyResolved() {
			return this.fullyResolved;
		}

		private Entry<?> entry(PipelineHandle handle) {
			Entry<?> entry = this.entries.get(handle.getIndex());
			if (entry != handle) {
				throw new IllegalArgumentException("handle does not belong to this pipeline result");
			}
			return entry;
		}

	}

}

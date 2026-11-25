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
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import io.lettuce.core.TransactionResult;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.cluster.SlotHash;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;

import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.exception.QueueFullException;
import io.github.easyredis.core.metrics.CommandOutcome;
import io.github.easyredis.core.scope.CommandContext;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.scope.WorkToken;
import io.github.easyredis.core.transport.BlockingCommandPool.PooledConnection;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Lettuce-backed {@code MULTI}/{@code EXEC} transaction owned by
 * {@link EasyRedisClient#transaction(TransactionCallback)}. Borrows one dedicated
 * master-pinned connection from the bounded dedicated-connection pool, issues
 * {@code MULTI} up front, queues the callback's commands through the constrained
 * {@link TransactionCommands} view and settles each of them individually on {@code EXEC}.
 * Redis never rolls back; per-command outcomes are the honest contract. A connection is
 * returned to the pool only when every queued command resolved cleanly; in cluster mode
 * every key of the transaction must hash to the same slot.
 *
 * @since 1.0.0
 */
final class LettuceRedisTransaction {

	private final String instanceName;

	private final WorkScopeManager scopeManager;

	private final CapacitySettings capacity;

	private final LettuceCommandExecutor executor;

	private final PooledConnection pooled;

	private final StatefulConnection<byte[], byte[]> connection;

	private final RedisAsyncCommands<byte[], byte[]> async;

	private final List<Entry<?>> entries = new ArrayList<>();

	private final ScopeAdmission admission;

	private long queuedBytes;

	private Integer transactionSlot;

	private State state = State.OPEN;

	private enum State {

		OPEN, EXECUTED, DISCARDED, CLOSED

	}

	LettuceRedisTransaction(EasyRedisConnectionFactory factory, WorkScopeManager scopeManager,
			CapacitySettings capacity, Duration borrowWait, LettuceCommandExecutor executor) {
		this.instanceName = factory.getInstanceName();
		this.scopeManager = scopeManager;
		this.capacity = capacity;
		this.executor = executor;
		this.admission = admit(scopeManager);
		boolean admissionHeld = true;
		PooledConnection borrowed = null;
		try {
			borrowed = factory.getPipelinePool().acquire(borrowWait);
			this.pooled = borrowed;
			this.connection = borrowed.connection();
			this.async = OpsSupport.asyncCommands(this.connection);
			// MULTI must be accepted before any queued command is sent
			this.async.multi().toCompletableFuture().get(borrowWait.toNanos(), TimeUnit.NANOSECONDS);
			admissionHeld = false;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("interrupted while starting MULTI for instance '" + this.instanceName + "'",
					ex);
		}
		catch (ExecutionException | TimeoutException ex) {
			throw new IllegalStateException(
					"could not start MULTI for instance '" + this.instanceName + "': " + ex.getMessage(), ex);
		}
		finally {
			if (admissionHeld) {
				if (borrowed != null) {
					borrowed.release(false);
				}
				this.admission.release();
			}
		}
	}

	/**
	 * Queue one command between {@code MULTI} and {@code EXEC}.
	 * @param operation short constant label (no key material)
	 * @param estimatedBytes estimated payload size charged against the byte budget
	 * @param keys the encoded keys touched by the command (may be empty); in cluster mode
	 * every key of the transaction must share one hash slot
	 * @param command the command against the async API of the exclusive connection
	 * @param <T> value type
	 * @return the handle identifying this command in the {@link MultiResult}
	 */
	synchronized <T> MultiHandle enqueue(String operation, long estimatedBytes, byte[][] keys,
			Function<RedisAsyncCommands<byte[], byte[]>, CompletionStage<T>> command) {
		if (this.state != State.OPEN) {
			throw new IllegalStateException("transaction for instance '" + this.instanceName + "' is already "
					+ this.state.name().toLowerCase() + "; create a new one");
		}
		if (this.entries.size() >= this.capacity.getMaxPipelineCommands()) {
			throw new QueueFullException(this.instanceName, "transaction command budget of "
					+ this.capacity.getMaxPipelineCommands() + " is exhausted; split the batch");
		}
		if (estimatedBytes < 0 || this.queuedBytes + estimatedBytes > this.capacity.getMaxPipelineBytes()) {
			throw new QueueFullException(this.instanceName, "transaction byte budget of "
					+ this.capacity.getMaxPipelineBytes() + " is exhausted; split the batch");
		}
		enforceSlot(keys);
		CompletionStage<T> stage = command.apply(this.async);
		Entry<T> entry = new Entry<>(this.entries.size(), operation, stage);
		this.entries.add(entry);
		this.queuedBytes += estimatedBytes;
		return entry;
	}

	/**
	 * Run {@code EXEC} and settle every queued command individually within the configured
	 * pipeline deadline. The connection is returned to the pool only when every command
	 * resolved cleanly; otherwise it is discarded.
	 * @return the per-command outcomes
	 */
	synchronized MultiResult exec() {
		if (this.state == State.CLOSED || this.state == State.DISCARDED) {
			throw new IllegalStateException("transaction for instance '" + this.instanceName + "' is already "
					+ this.state.name().toLowerCase());
		}
		if (this.state == State.EXECUTED) {
			throw new IllegalStateException(
					"transaction for instance '" + this.instanceName + "' was already executed");
		}
		this.state = State.EXECUTED;
		Duration deadline = this.capacity.getPipelineDeadline();
		long deadlineNanos = System.nanoTime() + deadline.toNanos();
		long startNanos = System.nanoTime();
		boolean clean = false;
		try {
			TransactionResult transactionResult = this.async.exec()
				.toCompletableFuture()
				.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
			if (transactionResult == null || transactionResult.wasDiscarded()) {
				// EXEC aborted (e.g. WATCH): provably nothing ran
				for (Entry<?> entry : this.entries) {
					entry.resolve(PipelineOutcome.NOT_SENT, null, null);
				}
				clean = true;
			}
			else {
				clean = awaitAll(deadlineNanos);
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			clean = markUnresolved(ex);
		}
		catch (ExecutionException | TimeoutException ex) {
			clean = markUnresolved(ex);
		}
		finally {
			release(clean);
		}
		MultiResult result = new DefaultMultiResult(new ArrayList<>(this.entries));
		this.executor.recordBatch("transaction", batchOutcome(), startNanos);
		return result;
	}

	/**
	 * Abort the transaction with {@code DISCARD}: every queued command resolves
	 * {@link PipelineOutcome#NOT_SENT} (provably never executed, safe to replay) and the
	 * connection is released.
	 */
	synchronized void discard() {
		if (this.state != State.OPEN) {
			return;
		}
		this.state = State.DISCARDED;
		boolean clean;
		try {
			this.async.discard()
				.toCompletableFuture()
				.get(this.capacity.getPipelineDeadline().toNanos(), TimeUnit.NANOSECONDS);
			clean = true;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			clean = false;
		}
		catch (ExecutionException | TimeoutException ex) {
			clean = false;
		}
		try {
			for (Entry<?> entry : this.entries) {
				entry.resolve(PipelineOutcome.NOT_SENT, null, null);
			}
		}
		finally {
			release(clean);
		}
	}

	/**
	 * Abort an open transaction (via {@link #discard()}); after {@code EXEC} or
	 * {@code DISCARD} the connection was already released and this is a no-op.
	 */
	synchronized void close() {
		if (this.state == State.CLOSED) {
			return;
		}
		if (this.state == State.OPEN) {
			discard();
		}
		this.state = State.CLOSED;
		// after EXECUTED/DISCARDED the connection was already released
	}

	/**
	 * Enforce the single-slot rule of cluster transactions: {@code MULTI}/{@code EXEC}
	 * runs on one node, so every key of this transaction must hash to the same slot.
	 * No-op outside cluster mode and for key-less commands.
	 * @param keys the encoded keys of the command being queued
	 */
	private void enforceSlot(byte[][] keys) {
		if (!(this.connection instanceof StatefulRedisClusterConnection) || keys.length == 0) {
			return;
		}
		for (byte[] key : keys) {
			int slot = SlotHash.getSlot(key);
			if (this.transactionSlot == null) {
				this.transactionSlot = slot;
			}
			else if (this.transactionSlot.intValue() != slot) {
				throw new CrossSlotException(this.instanceName,
						new LinkedHashSet<>(Arrays.asList(this.transactionSlot, slot)), keys.length);
			}
		}
	}

	/**
	 * Map the per-entry outcomes to one batch-level outcome:
	 * {@link CommandOutcome#UNKNOWN} when any entry is unknown,
	 * {@link CommandOutcome#FAILURE} when any entry failed or was never sent, otherwise
	 * {@link CommandOutcome#SUCCESS}.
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

	private boolean awaitAll(long deadlineNanos) {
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

	private boolean markUnresolved(Exception execFailure) {
		boolean allResolved = true;
		for (Entry<?> entry : this.entries) {
			if (entry.isResolved()) {
				continue;
			}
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
			// EXEC itself failed: transport state ambiguous for everything pending
			entry.resolve(PipelineOutcome.UNKNOWN, null, execFailure);
			allResolved = false;
		}
		return allResolved;
	}

	private void release(boolean reusable) {
		try {
			this.pooled.release(reusable);
		}
		finally {
			this.admission.release();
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

	private static final class Entry<T> implements MultiHandle {

		private final int index;

		private final String operation;

		private final CompletionStage<T> stage;

		private PipelineOutcome outcome;

		private Object value;

		private Throwable error;

		Entry(int index, String operation, CompletionStage<T> stage) {
			this.index = index;
			this.operation = operation;
			this.stage = stage;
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
			if (this.outcome == null) {
				this.outcome = outcome;
				this.value = value;
				this.error = error;
			}
		}

	}

	private static final class DefaultMultiResult implements MultiResult {

		private final List<Entry<?>> entries;

		DefaultMultiResult(List<Entry<?>> entries) {
			this.entries = Collections.unmodifiableList(entries);
		}

		@Override
		public int size() {
			return this.entries.size();
		}

		@Override
		public PipelineOutcome outcome(MultiHandle handle) {
			return entry(handle).outcome;
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T value(MultiHandle handle, Class<T> type) {
			Entry<?> entry = entry(handle);
			if (entry.outcome != PipelineOutcome.SUCCESS) {
				throw new IllegalStateException("command '" + entry.operation + "' has outcome " + entry.outcome
						+ "; only SUCCESS commands carry a value");
			}
			return (T) entry.value;
		}

		@Override
		public Throwable error(MultiHandle handle) {
			return entry(handle).error;
		}

		@Override
		public int successCount() {
			int count = 0;
			for (Entry<?> entry : this.entries) {
				if (entry.outcome == PipelineOutcome.SUCCESS) {
					count++;
				}
			}
			return count;
		}

		@Override
		public boolean isFullyResolved() {
			for (Entry<?> entry : this.entries) {
				if (entry.outcome == PipelineOutcome.NOT_SENT || entry.outcome == PipelineOutcome.UNKNOWN) {
					return false;
				}
			}
			return true;
		}

		private Entry<?> entry(MultiHandle handle) {
			Entry<?> entry = this.entries.get(handle.getIndex());
			if (entry != handle) {
				throw new IllegalArgumentException("handle does not belong to this result");
			}
			return entry;
		}

	}

}

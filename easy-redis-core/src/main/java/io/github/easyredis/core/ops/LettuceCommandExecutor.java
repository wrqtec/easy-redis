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
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

import io.lettuce.core.api.StatefulConnection;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.exception.ConnectionAcquisitionException;
import io.github.easyredis.core.exception.ResultUnknownException;
import io.github.easyredis.core.hotkey.HotKeyDetector;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.metrics.CommandOutcome;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.observability.EasyRedisObservation.CommandObservation;
import io.github.easyredis.core.observability.EasyRedisObservation.Scope;
import io.github.easyredis.core.observability.SlowCommandLogger;
import io.github.easyredis.core.resilience.RedisCommandContext;
import io.github.easyredis.core.resilience.RedisCommandExecutor;
import io.github.easyredis.core.retry.RetryExecutor;
import io.github.easyredis.core.retry.RetryMatrix.CommandCategory;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.CommandContext;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.scope.WorkToken;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;
import io.github.easyredis.core.transport.SyncCommandTimeoutSource;

/**
 * Internal execution engine behind every operations group. It applies implicit work-scope
 * admission, backpressure admission ({@link BackpressureGuard}), the retry matrix
 * ({@link RetryExecutor}) and finally connection acquisition. Key material never reaches
 * exception messages; the {@code operation} label is a short constant such as
 * {@code "string.get"}.
 *
 * <p>
 * Async operations never auto-retry: a dispatched asynchronous command cannot be
 * distinguished from an executed one after the fact, so failures surface in the returned
 * future and the caller decides. The permit and scope admission are held until the source
 * command completes — cancelling the returned future must never release server-side work
 * early.
 *
 * @author Easy Redis contributors
 */
final class LettuceCommandExecutor {

	private final EasyRedisConnectionFactory factory;

	private final BackpressureGuard backpressure;

	private final EasyRedisWorkScope commandScope;

	private final RetryExecutor retryExecutor;

	private final RetrySettings retrySettings;

	private volatile Duration commandTimeout;

	private final EasyRedisMetrics metrics;

	private final SlowCommandLogger slowLog;

	private final RedisCommandExecutor commandExecutor;

	private final boolean directCommandExecutor;

	private final EasyRedisObservation observation;

	private final boolean noopObservation;

	private final HotKeyDetector hotKeyDetector;

	LettuceCommandExecutor(EasyRedisConnectionFactory factory, BackpressureGuard backpressure,
			WorkScopeManager scopeManager, RetrySettings retrySettings, Duration commandTimeout) {
		this(factory, backpressure, scopeManager, retrySettings, commandTimeout, EasyRedisMetrics.noop(), null);
	}

	LettuceCommandExecutor(EasyRedisConnectionFactory factory, BackpressureGuard backpressure,
			WorkScopeManager scopeManager, RetrySettings retrySettings, Duration commandTimeout,
			EasyRedisMetrics metrics, SlowCommandLogger slowLog) {
		this(factory, backpressure, scopeManager, retrySettings, commandTimeout, metrics, slowLog, null);
	}

	LettuceCommandExecutor(EasyRedisConnectionFactory factory, BackpressureGuard backpressure,
			WorkScopeManager scopeManager, RetrySettings retrySettings, Duration commandTimeout,
			EasyRedisMetrics metrics, SlowCommandLogger slowLog, RedisCommandExecutor commandExecutor) {
		this(factory, backpressure, scopeManager, retrySettings, commandTimeout, metrics, slowLog, commandExecutor,
				EasyRedisObservation.noop());
	}

	LettuceCommandExecutor(EasyRedisConnectionFactory factory, BackpressureGuard backpressure,
			WorkScopeManager scopeManager, RetrySettings retrySettings, Duration commandTimeout,
			EasyRedisMetrics metrics, SlowCommandLogger slowLog, RedisCommandExecutor commandExecutor,
			EasyRedisObservation observation) {
		this(factory, backpressure, scopeManager, retrySettings, commandTimeout, metrics, slowLog, commandExecutor,
				observation, null);
	}

	LettuceCommandExecutor(EasyRedisConnectionFactory factory, BackpressureGuard backpressure,
			WorkScopeManager scopeManager, RetrySettings retrySettings, Duration commandTimeout,
			EasyRedisMetrics metrics, SlowCommandLogger slowLog, RedisCommandExecutor commandExecutor,
			EasyRedisObservation observation, HotKeyDetector hotKeyDetector) {
		this.factory = factory;
		this.backpressure = backpressure;
		this.commandScope = scopeManager.openScope();
		this.retryExecutor = new RetryExecutor(factory.getInstanceName());
		this.retrySettings = retrySettings;
		this.commandTimeout = commandTimeout;
		this.metrics = (metrics != null) ? metrics : EasyRedisMetrics.noop();
		this.slowLog = slowLog;
		this.commandExecutor = (commandExecutor != null) ? commandExecutor : RedisCommandExecutor.direct();
		this.directCommandExecutor = this.commandExecutor == RedisCommandExecutor.direct();
		this.observation = (observation != null) ? observation : EasyRedisObservation.noop();
		this.noopObservation = this.observation == EasyRedisObservation.noop();
		this.hotKeyDetector = hotKeyDetector;
	}

	void updateCommandTimeout(Duration commandTimeout) {
		this.commandTimeout = commandTimeout;
	}

	/**
	 * Stop implicit admissions while the shutdown coordinator drains existing command
	 * tokens. Explicit work scopes and tokens retain their independent lifecycle.
	 */
	void close() {
		this.commandScope.close();
	}

	/**
	 * Run a synchronous command through admission, backpressure and the retry matrix.
	 * @param operation short constant label (no key material)
	 * @param category retry-matrix category
	 * @param readOnly whether the read connection may serve this command
	 * @param estimatedBytes estimated request size for the queued-bytes budget
	 * @param command the actual command against the connection
	 * @param <T> result type
	 * @return the command result
	 */
	<T> T execute(String operation, CommandCategory category, boolean readOnly, long estimatedBytes,
			Function<StatefulConnection<byte[], byte[]>, T> command) {
		return execute(operation, category, readOnly, estimatedBytes, null, command);
	}

	/**
	 * Run a synchronous command, attaching an opaque detail (e.g. a masked key
	 * fingerprint) to the slow-command event. The detail never reaches metric tags.
	 * @param operation short constant label (no key material)
	 * @param category retry-matrix category
	 * @param readOnly whether the read connection may serve this command
	 * @param estimatedBytes estimated request size for the queued-bytes budget
	 * @param detail opaque slow-log detail, {@code null} for none
	 * @param command the actual command against the connection
	 * @param <T> result type
	 * @return the command result
	 */
	<T> T execute(String operation, CommandCategory category, boolean readOnly, long estimatedBytes, String detail,
			Function<StatefulConnection<byte[], byte[]>, T> command) {
		return execute(operation, category, readOnly, estimatedBytes, detail, false, command);
	}

	/**
	 * Run a synchronous command with a logical key whose slow-log fingerprint is
	 * materialized only for an eligible slow event. The original key never reaches metric
	 * tags, resilience or command observation.
	 * @param operation short constant label (no key material)
	 * @param category retry-matrix category
	 * @param readOnly whether the read connection may serve this command
	 * @param estimatedBytes estimated request size for the queued-bytes budget
	 * @param logicalKey original logical key used only for lazy slow-log masking
	 * @param command the actual command against the connection
	 * @param <T> result type
	 * @return the command result
	 */
	<T> T executeWithLogicalKey(String operation, CommandCategory category, boolean readOnly, long estimatedBytes,
			String logicalKey, Function<StatefulConnection<byte[], byte[]>, T> command) {
		return execute(operation, category, readOnly, estimatedBytes, logicalKey, true, command);
	}

	private <T> T execute(String operation, CommandCategory category, boolean readOnly, long estimatedBytes,
			String detail, boolean logicalKeyDetail, Function<StatefulConnection<byte[], byte[]>, T> command) {
		if (this.directCommandExecutor && this.noopObservation) {
			return executeSync(operation, category, readOnly, estimatedBytes, detail, logicalKeyDetail, command);
		}
		Supplier<T> action = this.noopObservation
				? () -> executeSync(operation, category, readOnly, estimatedBytes, detail, logicalKeyDetail, command)
				: () -> observeSync(operation, () -> executeSync(operation, category, readOnly, estimatedBytes, detail,
						logicalKeyDetail, command));
		RedisCommandContext context = RedisCommandContext.of(this.factory.getInstanceName(), operation);
		return this.commandExecutor.execute(context, action);
	}

	private <T> T executeSync(String operation, CommandCategory category, boolean readOnly, long estimatedBytes,
			String detail, boolean logicalKeyDetail, Function<StatefulConnection<byte[], byte[]>, T> command) {
		return executeScoped(() -> {
			try (BackpressureGuard.Permit permit = this.backpressure.acquire(this.commandTimeout, estimatedBytes)) {
				long startNanos = System.nanoTime();
				try {
					T result = this.retryExecutor.execute(operation, category, this.retrySettings, () -> {
						StatefulConnection<byte[], byte[]> connection = acquire(readOnly, operation);
						boolean synchronous = SyncCommandTimeoutSource.enterSynchronous();
						try {
							return command.apply(connection);
						}
						finally {
							SyncCommandTimeoutSource.exitSynchronous(synchronous);
						}
					});
					record(operation, CommandOutcome.SUCCESS, startNanos, detail, logicalKeyDetail);
					return result;
				}
				catch (ResultUnknownException ex) {
					record(operation, CommandOutcome.UNKNOWN, startNanos, detail, logicalKeyDetail);
					throw ex;
				}
				catch (RuntimeException ex) {
					record(operation, CommandOutcome.FAILURE, startNanos, detail, logicalKeyDetail);
					throw ex;
				}
			}
		});
	}

	/**
	 * Run an asynchronous command. Admission (scope + permit) is synchronous and bounded;
	 * the dispatch itself never blocks the caller. The permit is released when the source
	 * command completes; cancelling the returned future does not release server-side
	 * work.
	 * @param operation short constant label (no key material)
	 * @param readOnly whether the read connection may serve this command
	 * @param estimatedBytes estimated request size for the queued-bytes budget
	 * @param command the async command against the connection
	 * @param <T> result type
	 * @return a future completing with the command result
	 */
	<T> CompletableFuture<T> executeAsync(String operation, boolean readOnly, long estimatedBytes,
			Function<StatefulConnection<byte[], byte[]>, CompletionStage<T>> command) {
		return executeAsync(operation, readOnly, estimatedBytes, (String) null, command);
	}

	/**
	 * Run an asynchronous command, attaching an opaque detail (e.g. a masked key
	 * fingerprint) to the slow-command event. The detail never reaches metric tags.
	 * @param operation short constant label (no key material)
	 * @param readOnly whether the read connection may serve this command
	 * @param estimatedBytes estimated request size for the queued-bytes budget
	 * @param detail opaque slow-log detail, {@code null} for none
	 * @param command the async command against the connection
	 * @param <T> result type
	 * @return a future completing with the command result
	 */
	<T> CompletableFuture<T> executeAsync(String operation, boolean readOnly, long estimatedBytes, String detail,
			Function<StatefulConnection<byte[], byte[]>, CompletionStage<T>> command) {
		return executeAsync(operation, readOnly, estimatedBytes, detail, command, Function.identity());
	}

	/**
	 * Run an asynchronous command and apply its value mapping in the same completion
	 * callback that records observation and releases admission. The returned future stays
	 * independent of the dispatched Lettuce command, so caller cancellation cannot
	 * release server-side work early.
	 * @param operation short constant label (no key material)
	 * @param readOnly whether the read connection may serve this command
	 * @param estimatedBytes estimated request size for the queued-bytes budget
	 * @param command the async command against the connection
	 * @param resultMapper mapping applied after a successful command completion
	 * @param <T> command result type
	 * @param <R> exposed result type
	 * @return a future completing with the mapped result
	 */
	<T, R> CompletableFuture<R> executeAsync(String operation, boolean readOnly, long estimatedBytes,
			Function<StatefulConnection<byte[], byte[]>, CompletionStage<T>> command,
			Function<? super T, ? extends R> resultMapper) {
		return executeAsync(operation, readOnly, estimatedBytes, null, command, resultMapper);
	}

	private <T, R> CompletableFuture<R> executeAsync(String operation, boolean readOnly, long estimatedBytes,
			String detail, Function<StatefulConnection<byte[], byte[]>, CompletionStage<T>> command,
			Function<? super T, ? extends R> resultMapper) {
		if (this.directCommandExecutor) {
			return executeAsyncInternal(operation, readOnly, estimatedBytes, detail, command, resultMapper);
		}
		Supplier<CompletionStage<R>> action = () -> executeAsyncInternal(operation, readOnly, estimatedBytes, detail,
				command, resultMapper);
		RedisCommandContext context = RedisCommandContext.of(this.factory.getInstanceName(), operation);
		return this.commandExecutor.executeAsync(context, action);
	}

	private <T, R> CompletableFuture<R> executeAsyncInternal(String operation, boolean readOnly, long estimatedBytes,
			String detail, Function<StatefulConnection<byte[], byte[]>, CompletionStage<T>> command,
			Function<? super T, ? extends R> resultMapper) {
		CommandObservation observed = this.noopObservation ? null : startObservation(operation);
		AsyncCommandCompletion<T, R> result = new AsyncCommandCompletion<>(operation, detail, resultMapper, observed);
		WorkToken admission = null;
		BackpressureGuard.Permit permit;
		Scope admissionScope = openObservationScope(observed);
		try {
			admission = admit();
			permit = this.backpressure.acquire(this.commandTimeout, estimatedBytes);
		}
		catch (RuntimeException | Error ex) {
			closeObservationScope(admissionScope);
			closeAdmission(admission);
			errorObservation(observed, ex);
			stopObservation(observed);
			result.completeExceptionally(ex);
			return result;
		}
		closeObservationScope(admissionScope);
		Scope dispatchScope = openObservationScope(observed);
		try {
			CompletionStage<T> stage = command.apply(acquire(readOnly, operation));
			result.bind(permit, admission, System.nanoTime());
			stage.whenComplete(result);
		}
		catch (RuntimeException | Error ex) {
			permit.close();
			closeAdmission(admission);
			closeObservationScope(dispatchScope);
			errorObservation(observed, ex);
			stopObservation(observed);
			result.completeExceptionally(ex);
			return result;
		}
		closeObservationScope(dispatchScope);
		return result;
	}

	/**
	 * Run a server-side blocking command on the dedicated blocking pool. The pool's own
	 * bound replaces the backpressure permit; blocking commands never auto-retry and
	 * never touch the multiplexed connection.
	 * @param operation short constant label (no key material)
	 * @param maxWait how long the command may block server-side plus pool wait
	 * @param command the blocking command against a pooled connection
	 * @param <T> result type
	 * @return the command result
	 */
	<T> T executeBlocking(String operation, Duration maxWait, Function<StatefulConnection<byte[], byte[]>, T> command) {
		return executeBlocking(operation, maxWait, null, command);
	}

	/**
	 * Run a server-side blocking command, attaching an opaque detail (e.g. a masked key
	 * fingerprint) to the slow-command event. The detail never reaches metric tags.
	 * @param operation short constant label (no key material)
	 * @param maxWait how long the command may block server-side plus pool wait
	 * @param detail opaque slow-log detail, {@code null} for none
	 * @param command the blocking command against a pooled connection
	 * @param <T> result type
	 * @return the command result
	 */
	<T> T executeBlocking(String operation, Duration maxWait, String detail,
			Function<StatefulConnection<byte[], byte[]>, T> command) {
		Supplier<T> action = this.noopObservation ? () -> executeBlockingInternal(operation, maxWait, detail, command)
				: () -> observeSync(operation, () -> executeBlockingInternal(operation, maxWait, detail, command));
		if (this.directCommandExecutor) {
			return action.get();
		}
		RedisCommandContext context = RedisCommandContext.of(this.factory.getInstanceName(), operation);
		return this.commandExecutor.execute(context, action);
	}

	private <T> T executeBlockingInternal(String operation, Duration maxWait, String detail,
			Function<StatefulConnection<byte[], byte[]>, T> command) {
		return executeScoped(() -> {
			long startNanos = System.nanoTime();
			try {
				T result = this.factory.getBlockingCommandPool().execute(maxWait, command);
				record(operation, CommandOutcome.SUCCESS, startNanos, detail);
				return result;
			}
			catch (RuntimeException ex) {
				record(operation, CommandOutcome.FAILURE, startNanos, detail);
				throw ex;
			}
		});
	}

	private <T> T observeSync(String operation, Supplier<T> action) {
		CommandObservation observed = startObservation(operation);
		Scope scope = observed.openScope();
		try {
			return action.get();
		}
		catch (RuntimeException | Error ex) {
			observed.error(ex);
			throw ex;
		}
		finally {
			scope.close();
			observed.stop();
		}
	}

	private CommandObservation startObservation(String operation) {
		return this.observation.start(this.factory.getInstanceName(), operation);
	}

	/**
	 * Record one batch-level execution (a pipeline flush or a transaction {@code EXEC})
	 * through the same metrics timer, outcome counters and slow-command logger used for
	 * single commands. Keeps the batch paths visible without changing the per-command
	 * contract.
	 * @param operation short constant label, e.g. {@code "pipeline"} or
	 * {@code "transaction"}
	 * @param outcome the batch-level outcome
	 * @param startNanos {@link System#nanoTime()} taken when the flush started
	 */
	void recordBatch(String operation, CommandOutcome outcome, long startNanos) {
		recordBatch(operation, outcome, startNanos, null);
	}

	/**
	 * Record one batch-level execution with an opaque slow-log detail attached.
	 * @param operation short constant label, e.g. {@code "pipeline"} or
	 * {@code "transaction"}
	 * @param outcome the batch-level outcome
	 * @param startNanos {@link System#nanoTime()} taken when the flush started
	 * @param detail opaque slow-log detail, {@code null} for none
	 */
	void recordBatch(String operation, CommandOutcome outcome, long startNanos, String detail) {
		record(operation, outcome, startNanos, detail);
	}

	void observeKey(KeyCodec keyCodec, String logicalKey) {
		if (this.hotKeyDetector != null) {
			this.hotKeyDetector.record(keyCodec, logicalKey);
		}
	}

	private void record(String operation, CommandOutcome outcome, long startNanos, String detail) {
		record(operation, outcome, startNanos, detail, false);
	}

	private void record(String operation, CommandOutcome outcome, long startNanos, String detail,
			boolean logicalKeyDetail) {
		long elapsedNanos = Math.max(0L, System.nanoTime() - startNanos);
		try {
			this.metrics.recordCommandNanos(operation, outcome, elapsedNanos);
		}
		catch (RuntimeException ex) {
			// A metrics implementation must never break command execution.
		}
		boolean slowLogged = false;
		if (this.slowLog != null) {
			slowLogged = logicalKeyDetail ? this.slowLog.maybeLogLogicalKey(operation, elapsedNanos, detail)
					: this.slowLog.maybeLog(operation, elapsedNanos, detail);
		}
		if (slowLogged) {
			this.metrics.recordSlowCommand(operation);
		}
	}

	/**
	 * Independent business future and the single source-stage completion callback.
	 * Keeping both roles in one internal object avoids a second capturing lambda per
	 * command while preserving cancellation and resource-lifetime semantics.
	 */
	private final class AsyncCommandCompletion<T, R> extends CompletableFuture<R> implements BiConsumer<T, Throwable> {

		private final String operation;

		private final String detail;

		private final Function<? super T, ? extends R> resultMapper;

		private final CommandObservation observed;

		private BackpressureGuard.Permit permit;

		private WorkToken admission;

		private long startNanos;

		AsyncCommandCompletion(String operation, String detail, Function<? super T, ? extends R> resultMapper,
				CommandObservation observed) {
			this.operation = operation;
			this.detail = detail;
			this.resultMapper = resultMapper;
			this.observed = observed;
		}

		void bind(BackpressureGuard.Permit permit, WorkToken admission, long startNanos) {
			this.permit = permit;
			this.admission = admission;
			this.startNanos = startNanos;
		}

		@Override
		public void accept(T value, Throwable failure) {
			Scope completionScope = openObservationScope(this.observed);
			try {
				this.permit.close();
				closeAdmission(this.admission);
				if (failure != null) {
					errorObservation(this.observed, failure);
					record(this.operation, asyncOutcome(failure), this.startNanos, this.detail);
					completeExceptionally(failure);
				}
				else {
					record(this.operation, CommandOutcome.SUCCESS, this.startNanos, this.detail);
					try {
						complete(this.resultMapper.apply(value));
					}
					catch (RuntimeException | Error ex) {
						// Mapping used to run after command observation had recorded
						// success.
						completeExceptionally(ex);
					}
				}
			}
			finally {
				closeObservationScope(completionScope);
				stopObservation(this.observed);
			}
		}

	}

	private static CommandOutcome asyncOutcome(Throwable failure) {
		Throwable current = failure;
		while (current instanceof CompletionException && current.getCause() != null) {
			current = current.getCause();
		}
		return (current instanceof ResultUnknownException) ? CommandOutcome.UNKNOWN : CommandOutcome.FAILURE;
	}

	private StatefulConnection<byte[], byte[]> acquire(boolean readOnly, String operation) {
		try {
			return readOnly ? this.factory.getReadConnection() : this.factory.getConnection();
		}
		catch (RuntimeException ex) {
			throw new ConnectionAcquisitionException(this.factory.getInstanceName(),
					operation + " could not acquire a connection and was not executed", ex);
		}
	}

	private <T> T executeScoped(Callable<T> action) {
		try {
			if (CommandContext.current() != null) {
				// Join the caller's existing scope instead of nesting implicit scopes.
				return action.call();
			}
			return this.commandScope.execute(action);
		}
		catch (RuntimeException | Error ex) {
			throw ex;
		}
		catch (Exception ex) {
			// The command and blocking-pool lambdas never raise checked exceptions.
			throw new IllegalStateException("unexpected checked exception", ex);
		}
	}

	private WorkToken admit() {
		if (CommandContext.current() != null) {
			// The caller already holds a work token; join without owning one.
			return null;
		}
		return this.commandScope.capture();
	}

	private static void closeAdmission(WorkToken admission) {
		if (admission != null) {
			admission.close();
		}
	}

	private static Scope openObservationScope(CommandObservation observed) {
		return (observed != null) ? observed.openScope() : null;
	}

	private static void closeObservationScope(Scope scope) {
		if (scope != null) {
			scope.close();
		}
	}

	private static void errorObservation(CommandObservation observed, Throwable failure) {
		if (observed != null) {
			observed.error(failure);
		}
	}

	private static void stopObservation(CommandObservation observed) {
		if (observed != null) {
			observed.stop();
		}
	}

}

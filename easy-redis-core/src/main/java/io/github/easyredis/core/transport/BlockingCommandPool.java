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
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import io.lettuce.core.api.StatefulConnection;

import io.github.easyredis.core.exception.BackpressureTimeoutException;

/**
 * Bounded pool of dedicated connections for blocking commands (BLPOP, XREAD BLOCK,
 * WATCH/MULTI sessions, …). A blocked connection cannot multiplex, so blocking work never
 * touches the shared multiplexed connections: it borrows one of at most
 * {@code maxConnections} dedicated connections, each serving exactly one caller at a
 * time. Borrow waits are bounded — there is no unbounded checkout queue — and broken
 * connections are discarded instead of returned.
 *
 * <p>
 * Retry contract (ADR-11): failures raised while opening a borrowed connection happen
 * before any byte was sent. The M2 command facade must wrap them as
 * {@link io.github.easyredis.core.exception.ConnectionAcquisitionException} so they are
 * classified as provably-not-executed and remain retryable.
 *
 * @author Easy Redis contributors
 */
public final class BlockingCommandPool implements AutoCloseable {

	/**
	 * Default number of dedicated blocking connections per instance.
	 */
	public static final int DEFAULT_MAX_CONNECTIONS = 4;

	private final Supplier<StatefulConnection<byte[], byte[]>> connectionSupplier;

	private final Semaphore permits;

	private final java.util.concurrent.BlockingQueue<StatefulConnection<byte[], byte[]>> idle;

	private final String instanceName;

	private final int maxConnections;

	private volatile boolean closed;

	/**
	 * Create a pool.
	 * @param connectionSupplier opens a new master-pinned dedicated connection; called at
	 * most {@code maxConnections} times
	 * @param maxConnections the connection bound, typically
	 * {@link #DEFAULT_MAX_CONNECTIONS DEFAULT_MAX_CONNECTIONS}
	 * @param instanceName the owning instance, used in exception messages
	 */
	public BlockingCommandPool(Supplier<StatefulConnection<byte[], byte[]>> connectionSupplier, int maxConnections,
			String instanceName) {
		if (maxConnections < 1) {
			throw new IllegalArgumentException("maxConnections must be >= 1");
		}
		this.connectionSupplier = connectionSupplier;
		this.permits = new Semaphore(maxConnections, true);
		this.idle = new java.util.concurrent.ArrayBlockingQueue<>(maxConnections);
		this.instanceName = instanceName;
		this.maxConnections = maxConnections;
	}

	/**
	 * Return the number of connections currently borrowed by callers (permits held).
	 * Read-only water level for the {@code easyredis.pool.active} gauge.
	 * @return borrowed connection count
	 */
	public int getActiveCount() {
		return this.maxConnections - this.permits.availablePermits();
	}

	/**
	 * Return the number of established connections currently idle in the pool. Read-only
	 * water level for the {@code easyredis.pool.idle} gauge.
	 * @return idle connection count
	 */
	public int getIdleCount() {
		return this.idle.size();
	}

	/**
	 * Borrow a dedicated connection, run the action and return the connection.
	 * <p>
	 * Timeout/discard contract (design §7.5): if the action throws — typically a command
	 * timeout — the connection is <strong>discarded, never returned to the pool</strong>,
	 * because a failed blocking command leaves the protocol state ambiguous. Only cleanly
	 * completed actions return their connection.
	 * @param maxWait bounded borrow wait, independent of the command timeout
	 * @param action the blocking work, executed by the calling thread
	 * @param <T> result type
	 * @return the action result
	 * @throws BackpressureTimeoutException when no connection became available within
	 * {@code maxWait}
	 */
	public <T> T execute(Duration maxWait, Function<StatefulConnection<byte[], byte[]>, T> action) {
		return execute(maxWait, action, result -> true);
	}

	/**
	 * Borrow a dedicated connection for a multi-call session (a pipeline). The caller
	 * must {@link PooledConnection#release(boolean) release} exactly once; releasing with
	 * {@code reusable=false} discards the connection because its protocol state is
	 * ambiguous (cancelled in-flight commands, unflushed buffers).
	 * @param maxWait bounded borrow wait
	 * @return the borrowed connection handle
	 * @throws BackpressureTimeoutException when no connection became available within
	 * {@code maxWait}
	 */
	public PooledConnection acquire(Duration maxWait) {
		if (this.closed) {
			throw new IllegalStateException("Blocking command pool for instance '" + this.instanceName + "' is closed");
		}
		boolean acquired;
		try {
			acquired = this.permits.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new BackpressureTimeoutException(this.instanceName,
					"interrupted while waiting for a blocking connection", ex);
		}
		if (!acquired) {
			throw new BackpressureTimeoutException(this.instanceName,
					"no blocking connection available within " + maxWait.toMillis() + " ms");
		}
		try {
			return new PooledConnection(pollHealthyOrCreate());
		}
		catch (RuntimeException ex) {
			this.permits.release();
			throw ex;
		}
	}

	/**
	 * A borrowed dedicated connection. {@link #release(boolean) release} returns the
	 * permit exactly once; the connection itself returns to the pool only when released
	 * as reusable, otherwise it is closed.
	 */
	public final class PooledConnection implements AutoCloseable {

		private final StatefulConnection<byte[], byte[]> connection;

		private final AtomicBoolean released = new AtomicBoolean();

		private PooledConnection(StatefulConnection<byte[], byte[]> connection) {
			this.connection = connection;
		}

		/**
		 * Return the borrowed connection.
		 * @return the connection
		 */
		public StatefulConnection<byte[], byte[]> connection() {
			return this.connection;
		}

		/**
		 * Release the borrow. Idempotent: only the first call has an effect.
		 * @param reusable whether the connection may return to the pool; {@code false}
		 * closes it because its protocol state is ambiguous
		 */
		public void release(boolean reusable) {
			if (this.released.compareAndSet(false, true)) {
				try {
					if (reusable) {
						returnOrDiscard(this.connection);
					}
					else {
						closeQuietly(this.connection);
					}
				}
				finally {
					BlockingCommandPool.this.permits.release();
				}
			}
		}

		/**
		 * Release as reusable. Callers whose work ended ambiguously must call
		 * {@link #release(boolean) release} with {@code false} instead.
		 */
		@Override
		public void close() {
			release(true);
		}

	}

	/**
	 * Borrow a dedicated connection, run the action and return the connection only when
	 * the action completed cleanly <em>and</em> {@code returnConnection} accepts the
	 * result. Pipelines use this to discard a connection whose batch finished with
	 * unresolved commands: a cancelled in-flight command leaves the protocol state
	 * ambiguous, so the connection must never be recycled.
	 * @param maxWait bounded borrow wait, independent of the command timeout
	 * @param action the work, executed by the calling thread
	 * @param returnConnection decides whether a cleanly completed action's connection may
	 * return to the pool
	 * @param <T> result type
	 * @return the action result
	 * @throws BackpressureTimeoutException when no connection became available within
	 * {@code maxWait}
	 */
	public <T> T execute(Duration maxWait, Function<StatefulConnection<byte[], byte[]>, T> action,
			Predicate<T> returnConnection) {
		if (this.closed) {
			throw new IllegalStateException("Blocking command pool for instance '" + this.instanceName + "' is closed");
		}
		boolean acquired;
		try {
			acquired = this.permits.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new BackpressureTimeoutException(this.instanceName,
					"interrupted while waiting for a blocking connection", ex);
		}
		if (!acquired) {
			throw new BackpressureTimeoutException(this.instanceName,
					"no blocking connection available within " + maxWait.toMillis() + " ms");
		}
		try {
			StatefulConnection<byte[], byte[]> connection = pollHealthyOrCreate();
			boolean reusable = false;
			try {
				T result = action.apply(connection);
				reusable = returnConnection.test(result);
				return result;
			}
			finally {
				if (reusable) {
					returnOrDiscard(connection);
				}
				else {
					// failed or ambiguous work: protocol state is unknown, never recycle
					closeQuietly(connection);
				}
			}
		}
		finally {
			this.permits.release();
		}
	}

	private StatefulConnection<byte[], byte[]> pollHealthyOrCreate() {
		StatefulConnection<byte[], byte[]> connection;
		while ((connection = this.idle.poll()) != null) {
			if (connection.isOpen()) {
				return connection;
			}
			closeQuietly(connection);
		}
		return this.connectionSupplier.get();
	}

	private void returnOrDiscard(StatefulConnection<byte[], byte[]> connection) {
		if (!this.closed && connection.isOpen() && this.idle.offer(connection)) {
			return;
		}
		closeQuietly(connection);
	}

	private static void closeQuietly(StatefulConnection<byte[], byte[]> connection) {
		try {
			connection.close();
		}
		catch (RuntimeException ex) {
			// closing must never fail the caller; the socket is dead anyway
		}
	}

	/**
	 * Close the pool and every idle connection. Connections currently borrowed are
	 * discarded when returned.
	 */
	@Override
	public void close() {
		this.closed = true;
		StatefulConnection<byte[], byte[]> connection;
		while ((connection = this.idle.poll()) != null) {
			closeQuietly(connection);
		}
	}

}

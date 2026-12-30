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

import io.lettuce.core.api.StatefulConnection;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;

/**
 * Connection factory for one logical Redis instance. Implementations own exactly one
 * Lettuce client and the connections derived from it. Construction never connects to
 * Redis: configuration errors already failed fast in
 * {@link EasyRedisInstanceConfig#builder(String, RedisMode)}, and a temporarily
 * unreachable Redis only surfaces when a connection is first requested (Lettuce
 * reconnects from there with the configured backoff).
 *
 * <p>
 * Retry contract (ADR-11): any failure raised while obtaining a connection from this
 * factory happens before a command byte was sent. Callers (the M2 command facade) must
 * wrap such failures as
 * {@link io.github.easyredis.core.exception.ConnectionAcquisitionException} so the retry
 * layer classifies them as provably-not-executed.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisConnectionFactory extends AutoCloseable {

	/**
	 * Return the logical instance name.
	 * @return the instance name
	 */
	String getInstanceName();

	/**
	 * Return the topology mode.
	 * @return the mode
	 */
	RedisMode getMode();

	/**
	 * Update the command timeout without replacing the client or its connections. Custom
	 * factories that do not support runtime updates reject the refresh transaction.
	 * @param timeout validated command timeout
	 */
	default void updateCommandTimeout(Duration timeout) {
		throw new UnsupportedOperationException("This connection factory does not support command-timeout refresh");
	}

	/**
	 * Return the master-pinned multiplexed connection, creating it on first use.
	 * Component-internal work always uses this connection regardless of the configured
	 * read preference.
	 * @return the master connection
	 */
	StatefulConnection<byte[], byte[]> getConnection();

	/**
	 * Return the read connection honoring the configured read preference, creating it on
	 * first use. In standalone mode this is the same connection as
	 * {@link #getConnection() getConnection}.
	 * @return the read connection
	 */
	StatefulConnection<byte[], byte[]> getReadConnection();

	/**
	 * Return the shared pub/sub connection, creating it on first use. Subscriptions are
	 * multiplexed on this single connection; delivery backpressure is handled by the
	 * pub/sub dispatcher, never by this connection.
	 * @return the pub/sub connection
	 */
	io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection();

	/**
	 * Return the bounded pool of dedicated connections for blocking commands. Blocking
	 * work never runs on the multiplexed connections.
	 * @return the blocking command pool
	 */
	BlockingCommandPool getBlockingCommandPool();

	/**
	 * Return the bounded pool of dedicated connections for pipelines. A pipeline borrows
	 * one connection exclusively, disables auto-flush, flushes once and returns the
	 * connection only when every dispatched command completed cleanly.
	 * @return the pipeline connection pool
	 */
	BlockingCommandPool getPipelinePool();

	/**
	 * Borrow a connection on which MULTI, all queued commands and EXEC are guaranteed to
	 * use the same physical master. Cluster callers provide the first command's hash
	 * slot; key-less transactions pass {@code null}. The default preserves source
	 * compatibility for custom factories, while the Lettuce factory overrides this with
	 * master-pinned direct connections rather than routing proxies.
	 * @param maxWait bounded pool wait
	 * @param slot Cluster hash slot, or {@code null} outside Cluster/for key-less
	 * commands
	 * @return exclusive transaction connection lease
	 */
	default TransactionConnection acquireTransactionConnection(Duration maxWait, Integer slot) {
		BlockingCommandPool.PooledConnection pooled = getPipelinePool().acquire(maxWait);
		return new TransactionConnection() {
			@Override
			public StatefulConnection<byte[], byte[]> connection() {
				return pooled.connection();
			}

			@Override
			public void release(boolean reusable) {
				pooled.release(reusable);
			}
		};
	}

	/**
	 * Exclusive transaction connection. Ambiguous protocol outcomes must be released with
	 * {@code reusable=false}; this both closes the socket and returns the pool permit.
	 */
	interface TransactionConnection extends AutoCloseable {

		StatefulConnection<byte[], byte[]> connection();

		void release(boolean reusable);

		@Override
		default void close() {
			release(true);
		}

	}

	/**
	 * Synchronously verify reachability (PING on the master connection). Used by the
	 * startup check when enabled; when disabled, admission is deferred to first use.
	 */
	void validate();

	/**
	 * Close connections and the underlying client, releasing the shared
	 * {@link EasyRedisClientResources} reference. Does not shut down externally managed
	 * resources.
	 */
	@Override
	void close();

}

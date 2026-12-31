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

import io.github.easyredis.core.health.RedisHealthChecker;
import io.github.easyredis.core.hotkey.HotKeyView;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.scope.EasyRedisWorkScope;

/**
 * Facade for all operations of one logical Redis instance. Operations are grouped by data
 * structure; every group shares the instance's admission control (work scope +
 * backpressure), retry matrix, key codec and serializer. Administrative operations are
 * deliberately absent — they live behind the separately enabled admin client.
 *
 * <p>
 * All keys are logical keys: the configured key prefix is applied transparently and raw
 * key material never appears in exceptions or logs. Dangerous commands ({@code KEYS},
 * {@code FLUSHALL}, …) are not offered here.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisClient extends AutoCloseable {

	/**
	 * String operations.
	 * @return the string operations group
	 */
	StringOps string();

	/**
	 * Hash operations.
	 * @return the hash operations group
	 */
	HashOps hash();

	/**
	 * List operations.
	 * @return the list operations group
	 */
	ListOps list();

	/**
	 * Set operations.
	 * @return the set operations group
	 */
	SetOps set();

	/**
	 * Sorted set operations.
	 * @return the sorted set operations group
	 */
	ZSetOps zset();

	/**
	 * Geospatial operations.
	 * @return the geo operations group
	 */
	GeoOps geo();

	/**
	 * HyperLogLog operations.
	 * @return the HyperLogLog operations group
	 */
	HyperLogLogOps hyperLogLog();

	/**
	 * Lua scripting operations. Only scripts pre-registered with the instance script
	 * registry run by default; arbitrary inline {@code EVAL} is an explicit opt-in.
	 * @return the script operations
	 */
	ScriptOps script();

	/**
	 * Pub/Sub publishing and subscriptions. Subscriptions run on a dedicated connection
	 * and dispatch to a bounded business pool; delivery is at-most-once.
	 * @return the Pub/Sub operations
	 */
	PubSubOps pubSub();

	/**
	 * Cursor-based keyspace scanning; the only key enumeration API. On a cluster the scan
	 * fans out to every master behind a composite cursor.
	 * @return the scan operations
	 */
	ScanOps scan();

	/**
	 * Generic key operations (existence, TTL, deletion, type). The {@code KEYS} command
	 * is never offered; use the cursor-based scan API instead.
	 * @return the generic key operations group
	 */
	KeyOps keys();

	/**
	 * Layered health check for this instance (design §12). Standalone/Sentinel run a
	 * bounded {@code PING}; cluster additionally verifies masters and slot coverage.
	 * Results are cached and single-flighted per the health-check settings.
	 * @return the health checker for this instance
	 */
	RedisHealthChecker healthChecker();

	/**
	 * Asynchronous view of this client. Async operations never auto-retry; failures
	 * surface in the returned futures.
	 * @return the async facade
	 */
	AsyncEasyRedisClient async();

	/**
	 * Run one bounded pipeline batch on an exclusively borrowed connection (design §8.2).
	 * The callback receives a constrained {@link PipelineCommands} view: logical keys go
	 * through the single {@code KeyCodec}, values through the instance serializer, and
	 * writes run the same policy hooks as the single-command API. The batch is bounded
	 * ({@code max-pipeline-commands}/{@code max-pipeline-bytes}), flushed once with a
	 * total deadline, and resolves every command to an individual
	 * {@link PipelineOutcome}; the connection returns to the pool only when every command
	 * resolved cleanly, and is always returned — even when the callback throws, in which
	 * case the batch is closed without flushing and the exception propagates.
	 * @param callback fills the batch, must not be {@code null}
	 * @return the per-command outcomes
	 */
	PipelineResult pipeline(PipelineCallback callback);

	/**
	 * Run one {@code MULTI}/{@code EXEC} transaction on a dedicated master-pinned
	 * connection borrowed from the bounded dedicated-connection pool. The callback
	 * receives a constrained {@link TransactionCommands} view with the same key
	 * codec/serializer/policy guarantees as {@link #pipeline(PipelineCallback) pipeline}.
	 * Redis never rolls back; every queued command carries its own outcome in the
	 * {@link MultiResult}. All keys must hash to the same slot in cluster mode. When the
	 * callback throws, the transaction is discarded and the exception propagates.
	 * @param callback queues the commands, must not be {@code null}
	 * @return the per-command outcomes
	 */
	MultiResult transaction(TransactionCallback callback);

	/**
	 * Open a long-lived work scope for components that run background work outside any
	 * request thread. Most callers never need this: operations join the ambient scope or
	 * open a short-lived root scope automatically.
	 * @return a new root scope; close it when the component stops
	 */
	EasyRedisWorkScope openScope();

	/**
	 * Return the logical instance name this client is bound to.
	 * @return the instance name
	 */
	String getInstanceName();

	/**
	 * Bounded read-only hot-key governance view. Disabled clients return an empty view;
	 * snapshots contain keyed HMAC identities and never raw keys.
	 * @return the per-instance hot-key view
	 */
	default HotKeyView hotKeys() {
		return HotKeyView.disabled();
	}

	/**
	 * Metrics facade of this instance, used by optional components for bounded
	 * operational counters. Implementations that do not expose metrics return a no-op
	 * facade.
	 * @return the metrics facade, never {@code null}
	 */
	default EasyRedisMetrics metrics() {
		return EasyRedisMetrics.noop();
	}

	/**
	 * Release resources held by this client. The client is unusable afterwards;
	 * subsequent operations fail fast. Does not close the shared connection factory.
	 */
	@Override
	void close();

}

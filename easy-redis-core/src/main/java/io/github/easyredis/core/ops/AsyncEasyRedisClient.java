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

/**
 * Asynchronous view of an {@link EasyRedisClient}. Every operation returns a
 * {@link java.util.concurrent.CompletableFuture} that composes with the caller's
 * asynchronous pipeline. Async operations never auto-retry: once dispatched, a failure
 * cannot be distinguished from an executed command, so it is reported to the caller.
 * Backpressure admission is held until the future completes — cancelling or timing out on
 * the caller side never releases server-side work early.
 *
 * @author Easy Redis contributors
 */
public interface AsyncEasyRedisClient {

	/**
	 * Async string operations.
	 * @return the async string operations group
	 */
	AsyncStringOps string();

	/**
	 * Async hash operations.
	 * @return the async hash operations group
	 */
	AsyncHashOps hash();

	/**
	 * Async list operations.
	 * @return the async list operations group
	 */
	AsyncListOps list();

	/**
	 * Async set operations.
	 * @return the async set operations group
	 */
	AsyncSetOps set();

	/**
	 * Async sorted set operations.
	 * @return the async sorted set operations group
	 */
	AsyncZSetOps zset();

	/**
	 * Async geospatial operations.
	 * @return the async geo operations group
	 */
	AsyncGeoOps geo();

	/**
	 * Async HyperLogLog operations.
	 * @return the async HyperLogLog operations group
	 */
	AsyncHyperLogLogOps hyperLogLog();

	/**
	 * Asynchronous Lua scripting operations.
	 * @return the asynchronous script operations
	 */
	AsyncScriptOps script();

	/**
	 * Asynchronous Pub/Sub publishing. Subscriptions live on the synchronous
	 * {@link EasyRedisClient#pubSub() pubSub} view because they are lifecycle-bound, not
	 * command-bound.
	 * @return the async Pub/Sub publisher
	 */
	AsyncPubSubOps pubSub();

	/**
	 * Async generic key operations.
	 * @return the async generic key operations group
	 */
	AsyncKeyOps keys();

}

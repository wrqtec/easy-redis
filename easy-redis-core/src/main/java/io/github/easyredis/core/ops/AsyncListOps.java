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

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous {@link ListOps}. Blocking pops are not offered asynchronously: a
 * server-side blocking wait must run on the dedicated blocking pool, never as a
 * multiplexed async command. Async operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
public interface AsyncListOps {

	/**
	 * Async variant of {@link ListOps#leftPush(String, Object...)}.
	 * @param key the logical key
	 * @param values the values, non-empty
	 * @return a future of the list length after the push
	 */
	CompletableFuture<Long> leftPush(String key, Object... values);

	/**
	 * Async variant of {@link ListOps#rightPush(String, Object...)}.
	 * @param key the logical key
	 * @param values the values, non-empty
	 * @return a future of the list length after the push
	 */
	CompletableFuture<Long> rightPush(String key, Object... values);

	/**
	 * Async variant of {@link ListOps#leftPop(String, Class)}.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of the head value, or {@code null}
	 */
	<T> CompletableFuture<T> leftPop(String key, Class<T> type);

	/**
	 * Async variant of {@link ListOps#rightPop(String, Class)}.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of the tail value, or {@code null}
	 */
	<T> CompletableFuture<T> rightPop(String key, Class<T> type);

	/**
	 * Async variant of {@link ListOps#range(String, long, long, Class)}.
	 * @param key the logical key
	 * @param start start index, inclusive
	 * @param end end index, inclusive
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of the values in list order
	 */
	<T> CompletableFuture<List<T>> range(String key, long start, long end, Class<T> type);

	/**
	 * Async variant of {@link ListOps#size(String) size}.
	 * @param key the logical key
	 * @return a future of the length
	 */
	CompletableFuture<Long> size(String key);

	/**
	 * Async variant of {@link ListOps#index(String, long, Class)}.
	 * @param key the logical key
	 * @param index the index
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of the element, or {@code null}
	 */
	<T> CompletableFuture<T> index(String key, long index, Class<T> type);

	/**
	 * Async variant of {@link ListOps#set(String, long, Object)}.
	 * @param key the logical key
	 * @param index the index
	 * @param value the new value
	 * @return a future completing when acknowledged
	 */
	CompletableFuture<Void> set(String key, long index, Object value);

	/**
	 * Async variant of {@link ListOps#remove(String, long, Object)}.
	 * @param key the logical key
	 * @param count removal semantics: &gt;0 from head, &lt;0 from tail, 0 all
	 * @param value the value to remove
	 * @return a future of the number of removed elements
	 */
	CompletableFuture<Long> remove(String key, long count, Object value);

	/**
	 * Async variant of {@link ListOps#trim(String, long, long)}.
	 * @param key the logical key
	 * @param start start index, inclusive
	 * @param end end index, inclusive
	 * @return a future completing when acknowledged
	 */
	CompletableFuture<Void> trim(String key, long start, long end);

}

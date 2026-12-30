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
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous {@link SetOps}. Async operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
public interface AsyncSetOps {

	/**
	 * Async variant of {@link SetOps#add(String, Object...)}.
	 * @param key the logical key
	 * @param values the members, non-empty
	 * @return a future of the number of members added
	 */
	CompletableFuture<Long> add(String key, Object... values);

	/**
	 * Async variant of {@link SetOps#remove(String, Object...)}.
	 * @param key the logical key
	 * @param values the members, non-empty
	 * @return a future of the number of members removed
	 */
	CompletableFuture<Long> remove(String key, Object... values);

	/**
	 * Async variant of {@link SetOps#members(String, Class)}.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the members
	 */
	<T> CompletableFuture<Set<T>> members(String key, Class<T> type);

	/**
	 * Async variant of {@link SetOps#isMember(String, Object)}.
	 * @param key the logical key
	 * @param value the member
	 * @return a future of whether the member exists
	 */
	CompletableFuture<Boolean> isMember(String key, Object value);

	/**
	 * Async variant of {@link SetOps#size(String) size}.
	 * @param key the logical key
	 * @return a future of the member count
	 */
	CompletableFuture<Long> size(String key);

	/**
	 * Async variant of {@link SetOps#pop(String, Class)}.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the popped member, or {@code null}
	 */
	<T> CompletableFuture<T> pop(String key, Class<T> type);

	/**
	 * Async variant of {@link SetOps#randomMembers(String, long, Class)}.
	 * @param key the logical key
	 * @param count the maximum number of members
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of random members
	 */
	<T> CompletableFuture<List<T>> randomMembers(String key, long count, Class<T> type);

	/**
	 * Async variant of {@link SetOps#intersect(String, List, Class)}.
	 * @param key the first logical key
	 * @param otherKeys the other logical keys, non-empty
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the intersection
	 */
	<T> CompletableFuture<Set<T>> intersect(String key, List<String> otherKeys, Class<T> type);

	/**
	 * Async variant of {@link SetOps#union(String, List, Class)}.
	 * @param key the first logical key
	 * @param otherKeys the other logical keys, non-empty
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the union
	 */
	<T> CompletableFuture<Set<T>> union(String key, List<String> otherKeys, Class<T> type);

	/**
	 * Async variant of {@link SetOps#difference(String, List, Class)}.
	 * @param key the first logical key
	 * @param otherKeys the other logical keys, non-empty
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the difference
	 */
	<T> CompletableFuture<Set<T>> difference(String key, List<String> otherKeys, Class<T> type);

}

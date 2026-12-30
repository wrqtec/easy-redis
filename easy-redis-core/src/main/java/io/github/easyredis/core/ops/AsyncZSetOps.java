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
 * Asynchronous {@link ZSetOps}. Async operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
public interface AsyncZSetOps {

	/**
	 * Async variant of {@link ZSetOps#add(String, Object, double)}.
	 * @param key the logical key
	 * @param member the member
	 * @param score the score
	 * @return a future of whether a new member was added
	 */
	CompletableFuture<Boolean> add(String key, Object member, double score);

	/**
	 * Async variant of {@link ZSetOps#addAll(String, List)}.
	 * @param key the logical key
	 * @param members the scored members, non-empty
	 * @return a future of the number of new members
	 */
	CompletableFuture<Long> addAll(String key, List<ScoredValue<Object>> members);

	/**
	 * Async variant of {@link ZSetOps#incrementScore(String, Object, double)}.
	 * @param key the logical key
	 * @param member the member
	 * @param delta the delta
	 * @return a future of the score after incrementing
	 */
	CompletableFuture<Double> incrementScore(String key, Object member, double delta);

	/**
	 * Async variant of {@link ZSetOps#score(String, Object)}.
	 * @param key the logical key
	 * @param member the member
	 * @return a future of the score, or {@code null}
	 */
	CompletableFuture<Double> score(String key, Object member);

	/**
	 * Async variant of {@link ZSetOps#range(String, long, long, Class)}.
	 * @param key the logical key
	 * @param start start rank, inclusive
	 * @param end end rank, inclusive
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the members in rank order
	 */
	<T> CompletableFuture<List<T>> range(String key, long start, long end, Class<T> type);

	/**
	 * Async variant of {@link ZSetOps#rangeWithScores(String, long, long, Class)}.
	 * @param key the logical key
	 * @param start start rank, inclusive
	 * @param end end rank, inclusive
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of scored members in rank order
	 */
	<T> CompletableFuture<List<ScoredValue<T>>> rangeWithScores(String key, long start, long end, Class<T> type);

	/**
	 * Async variant of {@link ZSetOps#reverseRange(String, long, long, Class)}.
	 * @param key the logical key
	 * @param start start rank, inclusive
	 * @param end end rank, inclusive
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the members in descending rank order
	 */
	<T> CompletableFuture<List<T>> reverseRange(String key, long start, long end, Class<T> type);

	/**
	 * Async variant of {@link ZSetOps#rangeByScore(String, String, String, Class)}.
	 * @param key the logical key
	 * @param minScore the minimum, Redis range syntax
	 * @param maxScore the maximum, Redis range syntax
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the members ordered by score
	 */
	<T> CompletableFuture<List<T>> rangeByScore(String key, String minScore, String maxScore, Class<T> type);

	/**
	 * Async variant of {@link ZSetOps#remove(String, Object...)}.
	 * @param key the logical key
	 * @param members the members, non-empty
	 * @return a future of the number of members removed
	 */
	CompletableFuture<Long> remove(String key, Object... members);

	/**
	 * Async variant of {@link ZSetOps#size(String) size}.
	 * @param key the logical key
	 * @return a future of the member count
	 */
	CompletableFuture<Long> size(String key);

	/**
	 * Async variant of {@link ZSetOps#rank(String, Object)}.
	 * @param key the logical key
	 * @param member the member
	 * @return a future of the zero-based rank, or {@code null}
	 */
	CompletableFuture<Long> rank(String key, Object member);

	/**
	 * Async variant of {@link ZSetOps#count(String, String, String)}.
	 * @param key the logical key
	 * @param minScore the minimum, Redis range syntax
	 * @param maxScore the maximum, Redis range syntax
	 * @return a future of the member count in range
	 */
	CompletableFuture<Long> count(String key, String minScore, String maxScore);

}

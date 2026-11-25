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

/**
 * Sorted set operations. Score ranges use Redis inclusive/exclusive syntax: {@code "[1"}
 * is inclusive, {@code "(1"} is exclusive; {@code "-inf"}/{@code "+inf"} are supported.
 *
 * @author Easy Redis contributors
 */
public interface ZSetOps {

	/**
	 * Add or update one member (ZADD).
	 * @param key the logical key
	 * @param member the member
	 * @param score the score
	 * @return {@code true} when a new member was added
	 */
	boolean add(String key, Object member, double score);

	/**
	 * Add or update members (ZADD).
	 * @param key the logical key
	 * @param members the scored members, non-empty
	 * @return the number of new members
	 */
	long addAll(String key, List<ScoredValue<Object>> members);

	/**
	 * Increment a member's score (ZINCRBY).
	 * @param key the logical key
	 * @param member the member
	 * @param delta the delta, may be negative
	 * @return the score after incrementing
	 */
	double incrementScore(String key, Object member, double delta);

	/**
	 * Get a member's score (ZSCORE), or {@code null} when absent.
	 * @param key the logical key
	 * @param member the member
	 * @return the score, or {@code null}
	 */
	Double score(String key, Object member);

	/**
	 * Members by rank, ascending (ZRANGE).
	 * @param key the logical key
	 * @param start start rank, inclusive; negative counts from the tail
	 * @param end end rank, inclusive; negative counts from the tail
	 * @param type the target type
	 * @param <T> the member type
	 * @return the members in rank order
	 */
	<T> List<T> range(String key, long start, long end, Class<T> type);

	/**
	 * Members and scores by rank, ascending (ZRANGE WITHSCORES).
	 * @param key the logical key
	 * @param start start rank, inclusive
	 * @param end end rank, inclusive
	 * @param type the target type
	 * @param <T> the member type
	 * @return scored members in rank order
	 */
	<T> List<ScoredValue<T>> rangeWithScores(String key, long start, long end, Class<T> type);

	/**
	 * Members by rank, descending (ZREVRANGE).
	 * @param key the logical key
	 * @param start start rank, inclusive
	 * @param end end rank, inclusive
	 * @param type the target type
	 * @param <T> the member type
	 * @return the members in descending rank order
	 */
	<T> List<T> reverseRange(String key, long start, long end, Class<T> type);

	/**
	 * Members by score range (ZRANGEBYSCORE).
	 * @param key the logical key
	 * @param minScore the minimum, Redis range syntax
	 * @param maxScore the maximum, Redis range syntax
	 * @param type the target type
	 * @param <T> the member type
	 * @return the members ordered by score
	 */
	<T> List<T> rangeByScore(String key, String minScore, String maxScore, Class<T> type);

	/**
	 * Remove members (ZREM).
	 * @param key the logical key
	 * @param members the members, non-empty
	 * @return the number of members removed
	 */
	long remove(String key, Object... members);

	/**
	 * Cardinality (ZCARD).
	 * @param key the logical key
	 * @return the member count
	 */
	long size(String key);

	/**
	 * Rank of a member, ascending (ZRANK), or {@code null} when absent.
	 * @param key the logical key
	 * @param member the member
	 * @return the zero-based rank, or {@code null}
	 */
	Long rank(String key, Object member);

	/**
	 * Count members in a score range (ZCOUNT).
	 * @param key the logical key
	 * @param minScore the minimum, Redis range syntax
	 * @param maxScore the maximum, Redis range syntax
	 * @return the member count in range
	 */
	long count(String key, String minScore, String maxScore);

}

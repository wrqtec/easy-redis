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

/**
 * Set operations. Multi-key set algebra ({@code SINTER}/{@code SUNION}/{@code SDIFF})
 * honors the cluster cross-slot policy.
 *
 * @author Easy Redis contributors
 */
public interface SetOps {

	/**
	 * Add members (SADD).
	 * @param key the logical key
	 * @param values the members, non-empty
	 * @return the number of members actually added
	 */
	long add(String key, Object... values);

	/**
	 * Remove members (SREM).
	 * @param key the logical key
	 * @param values the members, non-empty
	 * @return the number of members removed
	 */
	long remove(String key, Object... values);

	/**
	 * All members (SMEMBERS). Large sets must be paged by the caller via the scan API.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the member type
	 * @return the members
	 */
	<T> Set<T> members(String key, Class<T> type);

	/**
	 * Whether a member exists (SISMEMBER).
	 * @param key the logical key
	 * @param value the member
	 * @return {@code true} when present
	 */
	boolean isMember(String key, Object value);

	/**
	 * Cardinality (SCARD).
	 * @param key the logical key
	 * @return the member count
	 */
	long size(String key);

	/**
	 * Pop a random member (SPOP), or {@code null} when empty/missing.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the member type
	 * @return the popped member, or {@code null}
	 */
	<T> T pop(String key, Class<T> type);

	/**
	 * Get up to {@code count} random members without removing (SRANDMEMBER).
	 * @param key the logical key
	 * @param count the maximum number of members; negative allows duplicates
	 * @param type the target type
	 * @param <T> the member type
	 * @return random members
	 */
	<T> List<T> randomMembers(String key, long count, Class<T> type);

	/**
	 * Intersection of sets (SINTER).
	 * @param key the first logical key
	 * @param otherKeys the other logical keys, non-empty
	 * @param type the target type
	 * @param <T> the member type
	 * @return the intersection
	 */
	<T> Set<T> intersect(String key, List<String> otherKeys, Class<T> type);

	/**
	 * Union of sets (SUNION).
	 * @param key the first logical key
	 * @param otherKeys the other logical keys, non-empty
	 * @param type the target type
	 * @param <T> the member type
	 * @return the union
	 */
	<T> Set<T> union(String key, List<String> otherKeys, Class<T> type);

	/**
	 * Difference of sets (SDIFF, first key minus the others).
	 * @param key the first logical key
	 * @param otherKeys the other logical keys, non-empty
	 * @param type the target type
	 * @param <T> the member type
	 * @return the difference
	 */
	<T> Set<T> difference(String key, List<String> otherKeys, Class<T> type);

}

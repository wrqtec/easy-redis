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
import java.util.List;

/**
 * List operations. Blocking pops run on the dedicated blocking-command pool with its own
 * connections — they never occupy the shared command connection.
 *
 * @author Easy Redis contributors
 */
public interface ListOps {

	/**
	 * Prepend values (LPUSH); the last argument becomes the head.
	 * @param key the logical key
	 * @param values the values, non-empty
	 * @return the list length after the push
	 */
	long leftPush(String key, Object... values);

	/**
	 * Append values (RPUSH).
	 * @param key the logical key
	 * @param values the values, non-empty
	 * @return the list length after the push
	 */
	long rightPush(String key, Object... values);

	/**
	 * Pop the head (LPOP), or {@code null} when empty/missing.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the value type
	 * @return the head value, or {@code null}
	 */
	<T> T leftPop(String key, Class<T> type);

	/**
	 * Pop the tail (RPOP), or {@code null} when empty/missing.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the value type
	 * @return the tail value, or {@code null}
	 */
	<T> T rightPop(String key, Class<T> type);

	/**
	 * Blocking pop of the head (BLPOP) on the dedicated blocking pool.
	 * @param key the logical key
	 * @param timeout how long to wait server-side, must be positive
	 * @param type the target type
	 * @param <T> the value type
	 * @return the head value, or {@code null} on timeout
	 */
	<T> T blockingLeftPop(String key, Duration timeout, Class<T> type);

	/**
	 * Blocking pop of the tail (BRPOP) on the dedicated blocking pool.
	 * @param key the logical key
	 * @param timeout how long to wait server-side, must be positive
	 * @param type the target type
	 * @param <T> the value type
	 * @return the tail value, or {@code null} on timeout
	 */
	<T> T blockingRightPop(String key, Duration timeout, Class<T> type);

	/**
	 * Read a range (LRANGE). Unbounded full reads are the caller's responsibility; large
	 * lists should be paged.
	 * @param key the logical key
	 * @param start start index, inclusive; negative counts from the tail
	 * @param end end index, inclusive; negative counts from the tail
	 * @param type the target type
	 * @param <T> the value type
	 * @return the values in list order
	 */
	<T> List<T> range(String key, long start, long end, Class<T> type);

	/**
	 * Length of the list (LLEN).
	 * @param key the logical key
	 * @return the length
	 */
	long size(String key);

	/**
	 * Get the element at an index (LINDEX), or {@code null}.
	 * @param key the logical key
	 * @param index the index; negative counts from the tail
	 * @param type the target type
	 * @param <T> the value type
	 * @return the element, or {@code null}
	 */
	<T> T index(String key, long index, Class<T> type);

	/**
	 * Set the element at an index (LSET).
	 * @param key the logical key
	 * @param index the index; negative counts from the tail
	 * @param value the new value
	 */
	void set(String key, long index, Object value);

	/**
	 * Remove occurrences of a value (LREM).
	 * @param key the logical key
	 * @param count removal semantics: &gt;0 from head, &lt;0 from tail, 0 all
	 * @param value the value to remove
	 * @return the number of removed elements
	 */
	long remove(String key, long count, Object value);

	/**
	 * Trim to a range (LTRIM).
	 * @param key the logical key
	 * @param start start index, inclusive
	 * @param end end index, inclusive
	 */
	void trim(String key, long start, long end);

}

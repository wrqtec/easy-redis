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
import java.util.Collection;
import java.util.List;
import java.util.Map;

import io.github.easyredis.core.serializer.TypeRef;

/**
 * String operations. Values are serialized through the instance serializer; a missing key
 * always maps to {@code null} and never throws. Multi-key commands honor the cluster
 * cross-slot policy: in strict mode they fail fast when the keys span slots.
 *
 * @author Easy Redis contributors
 */
public interface StringOps {

	/**
	 * Get the value of a key, or {@code null} when missing.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the value type
	 * @return the deserialized value, or {@code null}
	 */
	<T> T get(String key, Class<T> type);

	/**
	 * Get the value of a key with generic type information.
	 * @param key the logical key
	 * @param type the target type reference
	 * @param <T> the value type
	 * @return the deserialized value, or {@code null}
	 */
	<T> T get(String key, TypeRef<T> type);

	/**
	 * Set a value without a TTL. Subject to the TTL policy (warn/reject when a TTL is
	 * required) and the existing-TTL policy (KEEPTTL when preserving).
	 * @param key the logical key
	 * @param value the value to serialize
	 */
	void set(String key, Object value);

	/**
	 * Set a value with a TTL.
	 * @param key the logical key
	 * @param value the value to serialize
	 * @param ttl the time to live, must be positive
	 */
	void set(String key, Object value, Duration ttl);

	/**
	 * Set only when absent (SET NX), without a TTL. Subject to the TTL policy.
	 * @param key the logical key
	 * @param value the value to serialize
	 * @return {@code true} when the value was set
	 */
	boolean setIfAbsent(String key, Object value);

	/**
	 * Set only when absent (SET NX PX).
	 * @param key the logical key
	 * @param value the value to serialize
	 * @param ttl the time to live, must be positive
	 * @return {@code true} when the value was set
	 */
	boolean setIfAbsent(String key, Object value, Duration ttl);

	/**
	 * Set only when present (SET XX PX).
	 * @param key the logical key
	 * @param value the value to serialize
	 * @param ttl the time to live, must be positive
	 * @return {@code true} when the value was set
	 */
	boolean setIfPresent(String key, Object value, Duration ttl);

	/**
	 * Atomically set a new value and return the old one.
	 * @param key the logical key
	 * @param value the new value
	 * @param type the target type
	 * @param <T> the value type
	 * @return the previous value, or {@code null}
	 */
	<T> T getAndSet(String key, Object value, Class<T> type);

	/**
	 * Get multiple values in one round trip. Missing keys map to {@code null} at their
	 * argument position; order is preserved exactly.
	 * @param keys the logical keys, non-empty
	 * @param type the target type
	 * @param <T> the value type
	 * @return values in argument order, {@code null} for missing keys
	 */
	<T> List<T> multiGet(Collection<String> keys, Class<T> type);

	/**
	 * Set multiple values in one round trip (MSET). Existing TTLs are cleared, matching
	 * Redis semantics. Entries are merged by logical key before encoding — a later entry
	 * with the same logical key wins — so duplicate logical keys never reach the wire as
	 * separate {@code byte[]} map entries.
	 * @param keyValues the logical keys and values, non-empty
	 */
	void multiSet(Map<String, ?> keyValues);

	/**
	 * Explicit non-atomic cross-slot multi-set. Each slot group is written with its own
	 * MSET; the batch is <b>not</b> atomic across groups and is never replayed as a
	 * whole. On a partial failure a {
	 * io.github.easyredis.core.exception.PartialMultiKeyException} reports every key as
	 * SUCCESS, NOT_SENT (safe to retry) or UNKNOWN (must be reconciled manually). Outside
	 * cluster mode this is identical to { #multiSet(Map)}.
	 * @param keyValues the logical keys and values, non-empty
	 */
	void multiSetAcrossSlots(Map<String, ?> keyValues);

	/**
	 * Increment by one (INCR). Fails fast when the value is not an integer.
	 * @param key the logical key
	 * @return the value after incrementing
	 */
	long increment(String key);

	/**
	 * Increment by a delta (INCRBY).
	 * @param key the logical key
	 * @param delta the delta, may be negative
	 * @return the value after incrementing
	 */
	long increment(String key, long delta);

	/**
	 * Increment by a floating point delta (INCRBYFLOAT).
	 * @param key the logical key
	 * @param delta the delta, may be negative
	 * @return the value after incrementing
	 */
	double increment(String key, double delta);

	/**
	 * Decrement by one (DECR).
	 * @param key the logical key
	 * @return the value after decrementing
	 */
	long decrement(String key);

	/**
	 * Decrement by a delta (DECRBY).
	 * @param key the logical key
	 * @param delta the delta, must be non-negative
	 * @return the value after decrementing
	 */
	long decrement(String key, long delta);

}

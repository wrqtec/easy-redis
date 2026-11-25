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

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Hash operations. Fields are raw strings; only values pass through the serializer.
 *
 * @author Easy Redis contributors
 */
public interface HashOps {

	/**
	 * Get one field value, or {@code null} when the field or key is missing.
	 * @param key the logical key
	 * @param field the hash field
	 * @param type the target type
	 * @param <T> the value type
	 * @return the value, or {@code null}
	 */
	<T> T get(String key, String field, Class<T> type);

	/**
	 * Get all field/value pairs. Large hashes must be paged by the caller via the scan
	 * API instead; this is the bounded convenience for known-small hashes.
	 * @param key the logical key
	 * @param valueType the target value type
	 * @param <T> the value type
	 * @return field to value mapping, empty when the key is missing
	 */
	<T> Map<String, T> getAll(String key, Class<T> valueType);

	/**
	 * Set one field.
	 * @param key the logical key
	 * @param field the hash field
	 * @param value the value
	 */
	void put(String key, String field, Object value);

	/**
	 * Set one field only when absent (HSETNX).
	 * @param key the logical key
	 * @param field the hash field
	 * @param value the value
	 * @return {@code true} when the field was set
	 */
	boolean putIfAbsent(String key, String field, Object value);

	/**
	 * Set multiple fields (HMSET).
	 * @param key the logical key
	 * @param fieldValues the field/value pairs, non-empty
	 */
	void putAll(String key, Map<String, ?> fieldValues);

	/**
	 * Delete fields (HDEL).
	 * @param key the logical key
	 * @param fields the fields, non-empty
	 * @return the number of fields removed
	 */
	long delete(String key, String... fields);

	/**
	 * Whether a field exists.
	 * @param key the logical key
	 * @param field the hash field
	 * @return {@code true} when present
	 */
	boolean hasField(String key, String field);

	/**
	 * Number of fields (HLEN).
	 * @param key the logical key
	 * @return the field count
	 */
	long size(String key);

	/**
	 * All field names (HKEYS).
	 * @param key the logical key
	 * @return the field names
	 */
	Set<String> fields(String key);

	/**
	 * Get multiple fields in one round trip (HMGET); missing fields map to {@code null}
	 * at their argument position.
	 * @param key the logical key
	 * @param fields the fields, non-empty
	 * @param type the target type
	 * @param <T> the value type
	 * @return values in argument order
	 */
	<T> List<T> multiGet(String key, Collection<String> fields, Class<T> type);

	/**
	 * Increment a numeric field (HINCRBY).
	 * @param key the logical key
	 * @param field the hash field
	 * @param delta the delta, may be negative
	 * @return the value after incrementing
	 */
	long increment(String key, String field, long delta);

}

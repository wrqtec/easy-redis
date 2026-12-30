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
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous {@link HashOps}. Async operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
public interface AsyncHashOps {

	/**
	 * Async variant of {@link HashOps#get(String, String, Class)}.
	 * @param key the logical key
	 * @param field the hash field
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of the value, or {@code null}
	 */
	<T> CompletableFuture<T> get(String key, String field, Class<T> type);

	/**
	 * Async variant of {@link HashOps#getAll(String, Class)}.
	 * @param key the logical key
	 * @param valueType the target value type
	 * @param <T> the value type
	 * @return a future of the field/value mapping
	 */
	<T> CompletableFuture<Map<String, T>> getAll(String key, Class<T> valueType);

	/**
	 * Async variant of {@link HashOps#put(String, String, Object)}.
	 * @param key the logical key
	 * @param field the hash field
	 * @param value the value
	 * @return a future completing when acknowledged
	 */
	CompletableFuture<Void> put(String key, String field, Object value);

	/**
	 * Async variant of {@link HashOps#putIfAbsent(String, String, Object)}.
	 * @param key the logical key
	 * @param field the hash field
	 * @param value the value
	 * @return a future of whether the field was set
	 */
	CompletableFuture<Boolean> putIfAbsent(String key, String field, Object value);

	/**
	 * Async variant of {@link HashOps#putAll(String, Map)}.
	 * @param key the logical key
	 * @param fieldValues the field/value pairs, non-empty
	 * @return a future completing when acknowledged
	 */
	CompletableFuture<Void> putAll(String key, Map<String, ?> fieldValues);

	/**
	 * Async variant of {@link HashOps#delete(String, String...)}.
	 * @param key the logical key
	 * @param fields the fields, non-empty
	 * @return a future of the number of fields removed
	 */
	CompletableFuture<Long> delete(String key, String... fields);

	/**
	 * Async variant of {@link HashOps#hasField(String, String)}.
	 * @param key the logical key
	 * @param field the hash field
	 * @return a future of whether the field exists
	 */
	CompletableFuture<Boolean> hasField(String key, String field);

	/**
	 * Async variant of {@link HashOps#size(String) size}.
	 * @param key the logical key
	 * @return a future of the field count
	 */
	CompletableFuture<Long> size(String key);

	/**
	 * Async variant of {@link HashOps#fields(String) fields}.
	 * @param key the logical key
	 * @return a future of the field names
	 */
	CompletableFuture<Set<String>> fields(String key);

	/**
	 * Async variant of {@link HashOps#multiGet(String, Collection, Class)}.
	 * @param key the logical key
	 * @param fields the fields, non-empty
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of values in argument order
	 */
	<T> CompletableFuture<List<T>> multiGet(String key, Collection<String> fields, Class<T> type);

	/**
	 * Async variant of {@link HashOps#increment(String, String, long)}.
	 * @param key the logical key
	 * @param field the hash field
	 * @param delta the delta
	 * @return a future of the value after incrementing
	 */
	CompletableFuture<Long> increment(String key, String field, long delta);

}

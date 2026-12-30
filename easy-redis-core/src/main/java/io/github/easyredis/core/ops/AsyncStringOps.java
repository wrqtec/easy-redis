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
import java.util.concurrent.CompletableFuture;

import io.github.easyredis.core.serializer.TypeRef;

/**
 * Asynchronous {@link StringOps}. Semantics are identical to the synchronous
 * counterparts; futures complete exceptionally with the same exception types. Async
 * operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
public interface AsyncStringOps {

	/**
	 * Async variant of {@link StringOps#get(String, Class)}.
	 * @param key the logical key
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of the value, or {@code null}
	 */
	<T> CompletableFuture<T> get(String key, Class<T> type);

	/**
	 * Async variant of {@link StringOps#get(String, TypeRef)}.
	 * @param key the logical key
	 * @param type the target type reference
	 * @param <T> the value type
	 * @return a future of the value, or {@code null}
	 */
	<T> CompletableFuture<T> get(String key, TypeRef<T> type);

	/**
	 * Async variant of {@link StringOps#set(String, Object)}.
	 * @param key the logical key
	 * @param value the value
	 * @return a future completing when the command is acknowledged
	 */
	CompletableFuture<Void> set(String key, Object value);

	/**
	 * Async variant of {@link StringOps#set(String, Object, Duration)}.
	 * @param key the logical key
	 * @param value the value
	 * @param ttl the time to live
	 * @return a future completing when the command is acknowledged
	 */
	CompletableFuture<Void> set(String key, Object value, Duration ttl);

	/**
	 * Async variant of {@link StringOps#setIfAbsent(String, Object)}.
	 * @param key the logical key
	 * @param value the value
	 * @return a future of whether the value was set
	 */
	CompletableFuture<Boolean> setIfAbsent(String key, Object value);

	/**
	 * Async variant of {@link StringOps#setIfAbsent(String, Object, Duration)}.
	 * @param key the logical key
	 * @param value the value
	 * @param ttl the time to live
	 * @return a future of whether the value was set
	 */
	CompletableFuture<Boolean> setIfAbsent(String key, Object value, Duration ttl);

	/**
	 * Async variant of {@link StringOps#setIfPresent(String, Object, Duration)}.
	 * @param key the logical key
	 * @param value the value
	 * @param ttl the time to live
	 * @return a future of whether the value was set
	 */
	CompletableFuture<Boolean> setIfPresent(String key, Object value, Duration ttl);

	/**
	 * Async variant of {@link StringOps#getAndSet(String, Object, Class)}.
	 * @param key the logical key
	 * @param value the new value
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of the previous value, or {@code null}
	 */
	<T> CompletableFuture<T> getAndSet(String key, Object value, Class<T> type);

	/**
	 * Async variant of {@link StringOps#multiGet(Collection, Class)}.
	 * @param keys the logical keys, non-empty
	 * @param type the target type
	 * @param <T> the value type
	 * @return a future of values in argument order
	 */
	<T> CompletableFuture<List<T>> multiGet(Collection<String> keys, Class<T> type);

	/**
	 * Async variant of {@link StringOps#multiSet(Map) multiSet}.
	 * @param keyValues the logical keys and values, non-empty
	 * @return a future completing when the command is acknowledged
	 */
	CompletableFuture<Void> multiSet(Map<String, ?> keyValues);

	/**
	 * Async variant of { StringOps#multiSetAcrossSlots(Map)}. Groups are written
	 * sequentially; a partial failure completes the future exceptionally with a {
	 * io.github.easyredis.core.exception.PartialMultiKeyException} carrying per-key
	 * outcomes.
	 * @param keyValues the logical keys and values, non-empty
	 * @return a future completed when every group was written
	 */
	CompletableFuture<Void> multiSetAcrossSlots(Map<String, ?> keyValues);

	/**
	 * Async variant of {@link StringOps#increment(String) increment}.
	 * @param key the logical key
	 * @return a future of the value after incrementing
	 */
	CompletableFuture<Long> increment(String key);

	/**
	 * Async variant of {@link StringOps#increment(String, long)}.
	 * @param key the logical key
	 * @param delta the delta
	 * @return a future of the value after incrementing
	 */
	CompletableFuture<Long> increment(String key, long delta);

	/**
	 * Async variant of {@link StringOps#increment(String, double)}.
	 * @param key the logical key
	 * @param delta the delta
	 * @return a future of the value after incrementing
	 */
	CompletableFuture<Double> increment(String key, double delta);

	/**
	 * Async variant of {@link StringOps#decrement(String) decrement}.
	 * @param key the logical key
	 * @return a future of the value after decrementing
	 */
	CompletableFuture<Long> decrement(String key);

	/**
	 * Async variant of {@link StringOps#decrement(String, long)}.
	 * @param key the logical key
	 * @param delta the delta
	 * @return a future of the value after decrementing
	 */
	CompletableFuture<Long> decrement(String key, long delta);

}

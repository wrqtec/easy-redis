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
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous {@link KeyOps}. Async operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
public interface AsyncKeyOps {

	/**
	 * Async variant of {@link KeyOps#delete(String...) delete}.
	 * @param keys the logical keys, non-empty
	 * @return a future of the number of keys removed
	 */
	CompletableFuture<Long> delete(String... keys);

	/**
	 * Async variant of { KeyOps#deleteAcrossSlots(java.util.Collection)}. Groups are
	 * deleted sequentially; a partial failure completes the future exceptionally with a {
	 * io.github.easyredis.core.exception.PartialMultiKeyException} carrying per-key
	 * outcomes.
	 * @param keys the logical keys, non-empty
	 * @return a future with the number of keys actually removed
	 */
	CompletableFuture<Long> deleteAcrossSlots(java.util.Collection<String> keys);

	/**
	 * Async variant of {@link KeyOps#exists(String...) exists}.
	 * @param keys the logical keys, non-empty
	 * @return a future of how many exist
	 */
	CompletableFuture<Long> exists(String... keys);

	/**
	 * Async variant of {@link KeyOps#expire(String, Duration)}.
	 * @param key the logical key
	 * @param ttl the time to live
	 * @return a future of whether the expiration was set
	 */
	CompletableFuture<Boolean> expire(String key, Duration ttl);

	/**
	 * Async variant of {@link KeyOps#timeToLive(String) timeToLive}.
	 * @param key the logical key
	 * @return a future of the TTL state; distinguishes missing, persistent and expiring
	 * keys and never completes with {@code null}
	 */
	CompletableFuture<KeyTtl> timeToLive(String key);

	/**
	 * Async variant of {@link KeyOps#persist(String) persist}.
	 * @param key the logical key
	 * @return a future of whether an expiration was removed
	 */
	CompletableFuture<Boolean> persist(String key);

	/**
	 * Async variant of {@link KeyOps#type(String) type}.
	 * @param key the logical key
	 * @return a future of the type name
	 */
	CompletableFuture<String> type(String key);

	/**
	 * Async variant of {@link KeyOps#rename(String, String)}.
	 * @param key the current logical key
	 * @param newKey the new logical key
	 * @return a future completing when acknowledged
	 */
	CompletableFuture<Void> rename(String key, String newKey);

	/**
	 * Async variant of {@link KeyOps#touch(String...) touch}.
	 * @param keys the logical keys, non-empty
	 * @return a future of the number of existing keys touched
	 */
	CompletableFuture<Long> touch(String... keys);

}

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

/**
 * Generic key operations. The {@code KEYS} command is never offered; use the cursor-based
 * scan API with a bounded budget instead. Multi-key commands honor the cluster cross-slot
 * policy.
 *
 * @author Easy Redis contributors
 */
public interface KeyOps {

	/**
	 * Delete keys (DEL).
	 * @param keys the logical keys, non-empty
	 * @return the number of keys actually removed
	 */
	long delete(String... keys);

	/**
	 * Explicit non-atomic cross-slot delete. Keys are grouped by hash slot and each group
	 * is deleted with its own DEL; the batch is <b>not</b> atomic across groups and is
	 * never replayed as a whole. On a partial failure a {
	 * io.github.easyredis.core.exception.PartialMultiKeyException} reports every key as
	 * SUCCESS, NOT_SENT (safe to retry) or UNKNOWN (must be reconciled manually). Outside
	 * cluster mode this is identical to { #delete(String...)}.
	 * @param keys the logical keys, non-empty
	 * @return the number of keys actually removed before any failure
	 */
	long deleteAcrossSlots(Collection<String> keys);

	/**
	 * Count how many of the given keys exist (EXISTS).
	 * @param keys the logical keys, non-empty
	 * @return how many exist
	 */
	long exists(String... keys);

	/**
	 * Set an expiration (EXPIRE). Setting a TTL on a missing key returns {@code false};
	 * nothing is created.
	 * @param key the logical key
	 * @param ttl the time to live, must be positive
	 * @return {@code true} when the expiration was set
	 */
	boolean expire(String key, Duration ttl);

	/**
	 * Remaining time to live (PTTL). The result distinguishes a missing key
	 * ({@link KeyTtl.State#MISSING MISSING}), a key that exists but has no expiration
	 * ({@link KeyTtl.State#PERSISTENT PERSISTENT}) and a key that expires after a known
	 * duration ({@link KeyTtl.State#EXPIRING EXPIRING}); the two negative {@code PTTL}
	 * sentinels are never conflated.
	 * @param key the logical key
	 * @return the TTL state, never {@code null}
	 */
	KeyTtl timeToLive(String key);

	/**
	 * Remove any expiration (PERSIST).
	 * @param key the logical key
	 * @return {@code true} when an expiration was removed
	 */
	boolean persist(String key);

	/**
	 * The Redis type of a key (TYPE), or {@code "none"} when missing.
	 * @param key the logical key
	 * @return the type name: {@code string}, {@code list}, {@code set}, {@code zset},
	 * {@code hash}, {@code stream} or {@code none}
	 */
	String type(String key);

	/**
	 * Rename a key (RENAME). Both keys must be in the same slot in cluster mode; the
	 * cross-slot policy applies.
	 * @param key the current logical key
	 * @param newKey the new logical key
	 */
	void rename(String key, String newKey);

	/**
	 * Touch keys to refresh their LRU/LFU information (TOUCH).
	 * @param keys the logical keys, non-empty
	 * @return the number of existing keys that were touched
	 */
	long touch(String... keys);

}

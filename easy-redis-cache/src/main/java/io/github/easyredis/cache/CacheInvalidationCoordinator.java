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
package io.github.easyredis.cache;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Framework-neutral cache-aside invalidation boundary. The caller supplies the actual
 * database transaction's afterCommit registration; no Redis write occurs before commit.
 */
public final class CacheInvalidationCoordinator<K, V> {

	private final MultiLevelCache<K, V> cache;

	public CacheInvalidationCoordinator(MultiLevelCache<K, V> cache) {
		this.cache = Objects.requireNonNull(cache, "cache must not be null");
	}

	/**
	 * Register one versioned invalidation after the surrounding database commit. The
	 * callback is not retained or delayed by this class; a delayed second delete is
	 * intentionally not implicit because it cannot repair a late in-flight loader.
	 * @param key logical cache key
	 * @param afterCommit transaction-specific registration (for example Spring
	 * synchronization)
	 */
	public void invalidateAfterCommit(K key, Consumer<Runnable> afterCommit) {
		Objects.requireNonNull(afterCommit, "afterCommit must not be null");
		afterCommit.accept(() -> this.cache.invalidate(key));
	}

	/**
	 * Invalidate immediately for callers that have already committed their business
	 * change.
	 */
	public long invalidateCommitted(K key) {
		return this.cache.invalidate(key);
	}

}

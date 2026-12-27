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

/** Local Caffeine + Redis cache with explicit version and stale semantics. */
public interface MultiLevelCache<K, V> extends AutoCloseable {

	CacheGetResult<V> get(K key);

	CacheGetResult<V> get(K key, CacheGetOptions options);

	/** Write a value or NULL marker and return its new monotonic version. */
	long put(K key, V value);

	/**
	 * Write only when the supplied business data version is not older than the stored
	 * one.
	 */
	long put(K key, V value, long dataVersion);

	/** Write a versioned NULL tombstone and publish invalidation. */
	long invalidate(K key);

	/** Return the maximum known local/remote version, or zero when absent. */
	long getVersion(K key);

	String getInstanceName();

	@Override
	void close();

}

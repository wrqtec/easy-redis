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

/**
 * Re-reads a key after an invalidation/version check. A successful result still publishes
 * the latest version through the cache; this compensates a lost Pub/Sub notification
 * without promising reliable message delivery.
 */
public final class CacheVersionReconciler<K, V> {

	private final MultiLevelCache<K, V> cache;

	public CacheVersionReconciler(MultiLevelCache<K, V> cache) {
		this.cache = Objects.requireNonNull(cache, "cache must not be null");
	}

	/**
	 * Compare the current version and perform an ordinary fresh read. No stale result is
	 * accepted and no invalidation deletes the Redis record.
	 * @return the greatest observed version, or zero when no value/version exists
	 */
	public long reconcile(K key) {
		long observed = this.cache.getVersion(key);
		CacheGetResult<V> result = this.cache.get(key, CacheGetOptions.builder().minimumVersion(observed).build());
		return result.isFound() ? Math.max(observed, result.getVersion()) : observed;
	}

}

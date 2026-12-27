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

/** Immutable versioned cache value, including an explicit NULL marker. */
public final class CacheValue<V> {

	private final long version;

	private final V value;

	private final boolean nullValue;

	private CacheValue(long version, V value, boolean nullValue) {
		if (version <= 0) {
			throw new CacheUsageException("version must be positive");
		}
		this.version = version;
		this.value = value;
		this.nullValue = nullValue;
	}

	public static <V> CacheValue<V> of(long version, V value) {
		if (value == null) {
			throw new CacheUsageException("use nullValue(version) for a NULL marker");
		}
		return new CacheValue<>(version, value, false);
	}

	public static <V> CacheValue<V> nullValue(long version) {
		return new CacheValue<>(version, null, true);
	}

	public long getVersion() {
		return this.version;
	}

	public V getValue() {
		return this.value;
	}

	public boolean isNullValue() {
		return this.nullValue;
	}

}

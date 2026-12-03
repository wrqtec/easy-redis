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

/** Distinguishes authoritative missing data from a cacheable null value. */
public final class CacheLoadResult<V> {

	private final boolean found;

	private final V value;

	private final boolean nullValue;

	private CacheLoadResult(boolean found, V value, boolean nullValue) {
		this.found = found;
		this.value = value;
		this.nullValue = nullValue;
	}

	public static <V> CacheLoadResult<V> of(V value) {
		if (value == null) {
			throw new CacheUsageException("use nullValue() for an authoritative null");
		}
		return new CacheLoadResult<>(true, value, false);
	}

	public static <V> CacheLoadResult<V> nullValue() {
		return new CacheLoadResult<>(true, null, true);
	}

	public static <V> CacheLoadResult<V> notFound() {
		return new CacheLoadResult<>(false, null, false);
	}

	public boolean isFound() {
		return this.found;
	}

	public V getValue() {
		return this.value;
	}

	public boolean isNullValue() {
		return this.nullValue;
	}

}

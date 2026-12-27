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

import java.util.Optional;

/** Result of one local/remote/loader lookup. */
public final class CacheGetResult<V> {

	private final boolean found;

	private final V value;

	private final boolean nullValue;

	private final long version;

	private final CacheSource source;

	private final boolean stale;

	private final Throwable error;

	private CacheGetResult(boolean found, V value, boolean nullValue, long version, CacheSource source, boolean stale,
			Throwable error) {
		this.found = found;
		this.value = value;
		this.nullValue = nullValue;
		this.version = version;
		this.source = source;
		this.stale = stale;
		this.error = error;
	}

	public static <V> CacheGetResult<V> found(V value, boolean nullValue, long version, CacheSource source,
			boolean stale, Throwable error) {
		return new CacheGetResult<>(true, value, nullValue, version, source, stale, error);
	}

	public static <V> CacheGetResult<V> miss() {
		return new CacheGetResult<>(false, null, false, 0, CacheSource.NONE, false, null);
	}

	public boolean isFound() {
		return this.found;
	}

	public V getValue() {
		return this.value;
	}

	public Optional<V> getOptionalValue() {
		return Optional.ofNullable(this.value);
	}

	public boolean isNullValue() {
		return this.nullValue;
	}

	public long getVersion() {
		return this.version;
	}

	public CacheSource getSource() {
		return this.source;
	}

	public boolean isStale() {
		return this.stale;
	}

	public Optional<Throwable> getError() {
		return Optional.ofNullable(this.error);
	}

}

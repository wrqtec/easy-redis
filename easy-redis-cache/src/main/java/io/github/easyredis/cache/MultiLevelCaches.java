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

import java.lang.reflect.Type;
import java.util.Objects;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/** Factory for cache instances with explicit serialization and key encoding. */
public final class MultiLevelCaches {

	private MultiLevelCaches() {
	}

	public static <K, V> Builder<K, V> builder(EasyRedisClient client, String name, CacheLoader<K, V> loader) {
		return new Builder<>(client, name, loader);
	}

	public static final class Builder<K, V> {

		private final EasyRedisClient client;

		private final String name;

		private final CacheLoader<K, V> loader;

		private EasyRedisSerializer serializer;

		private CacheSettings settings = CacheSettings.defaults();

		private CacheKeyEncoder<K> keyEncoder;

		private Type valueType;

		private Builder(EasyRedisClient client, String name, CacheLoader<K, V> loader) {
			this.client = Objects.requireNonNull(client, "client must not be null");
			if (name == null || name.trim().isEmpty()) {
				throw new CacheUsageException("cache name must not be blank");
			}
			this.name = name;
			this.loader = Objects.requireNonNull(loader, "loader must not be null");
		}

		public Builder<K, V> serializer(EasyRedisSerializer value) {
			this.serializer = value;
			return this;
		}

		public Builder<K, V> settings(CacheSettings value) {
			this.settings = Objects.requireNonNull(value, "settings must not be null");
			return this;
		}

		public Builder<K, V> keyEncoder(CacheKeyEncoder<K> value) {
			this.keyEncoder = value;
			return this;
		}

		public Builder<K, V> valueType(Type value) {
			this.valueType = value;
			return this;
		}

		public MultiLevelCache<K, V> build() {
			if (this.serializer == null) {
				throw new CacheUsageException("serializer must be configured explicitly");
			}
			if (this.keyEncoder == null) {
				throw new CacheUsageException("keyEncoder must be configured explicitly");
			}
			if (this.valueType == null) {
				throw new CacheUsageException("valueType must be configured explicitly");
			}
			return new MultiLevelCacheImpl<>(this.client, this.name, this.loader, this.serializer, this.settings,
					this.keyEncoder, this.valueType);
		}

	}

}

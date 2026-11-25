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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import io.lettuce.core.KeyValue;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link AsyncHashOps}. Async operations never auto-retry. Hash fields are
 * plain UTF-8 strings; only values pass through the serializer.
 *
 * @author Easy Redis contributors
 */
final class LettuceAsyncHashOps extends OpsSupport implements AsyncHashOps {

	LettuceAsyncHashOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public <T> CompletableFuture<T> get(String key, String field, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		return this.executor
			.executeAsync("hash.get", true, encodedKey.length + encodedField.length,
					connection -> asyncCommands(connection).hget(encodedKey, encodedField))
			.thenApply(value -> decodeValue(value, type));
	}

	@Override
	public <T> CompletableFuture<Map<String, T>> getAll(String key, Class<T> valueType) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("hash.getAll", true, encodedKey.length,
					connection -> asyncCommands(connection).hgetall(encodedKey))
			.thenApply(raw -> {
				Map<String, T> result = new LinkedHashMap<>();
				for (Map.Entry<byte[], byte[]> entry : raw.entrySet()) {
					result.put(LettuceStringOps.decodeUtf8(entry.getKey()), decodeValue(entry.getValue(), valueType));
				}
				return result;
			});
	}

	@Override
	public CompletableFuture<Void> put(String key, String field, Object value) {
		enforceRequireTtl(key, "hash.put");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		byte[] encodedValue = encodeValue(value);
		return this.executor.executeAsync("hash.put", false,
				encodedKey.length + encodedField.length + encodedValue.length,
				connection -> asyncCommands(connection).hset(encodedKey, encodedField, encodedValue)
					.thenApply(ack -> null));
	}

	@Override
	public CompletableFuture<Boolean> putIfAbsent(String key, String field, Object value) {
		enforceRequireTtl(key, "hash.putIfAbsent");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		byte[] encodedValue = encodeValue(value);
		return this.executor.executeAsync("hash.putIfAbsent", false,
				encodedKey.length + encodedField.length + encodedValue.length,
				connection -> asyncCommands(connection).hsetnx(encodedKey, encodedField, encodedValue));
	}

	@Override
	public CompletableFuture<Void> putAll(String key, Map<String, ?> fieldValues) {
		enforceRequireTtl(key, "hash.putAll");
		enforceBigCollection(key, "hash", fieldValues.size());
		byte[] encodedKey = encodeKey(key);
		Map<byte[], byte[]> encoded = new LinkedHashMap<>();
		long estimated = encodedKey.length;
		for (Map.Entry<String, ?> entry : fieldValues.entrySet()) {
			byte[] encodedField = LettuceStringOps.encodeUtf8(entry.getKey());
			byte[] encodedValue = encodeValue(entry.getValue());
			encoded.put(encodedField, encodedValue);
			estimated += encodedField.length + encodedValue.length;
		}
		long estimatedBytes = estimated;
		return this.executor.executeAsync("hash.putAll", false, estimatedBytes,
				connection -> asyncCommands(connection).hmset(encodedKey, encoded).thenApply(ack -> null));
	}

	@Override
	public CompletableFuture<Long> delete(String key, String... fields) {
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedFields = new byte[fields.length][];
		long estimated = encodedKey.length;
		for (int i = 0; i < fields.length; i++) {
			encodedFields[i] = LettuceStringOps.encodeUtf8(fields[i]);
			estimated += encodedFields[i].length;
		}
		long estimatedBytes = estimated;
		return this.executor.executeAsync("hash.delete", false, estimatedBytes,
				connection -> asyncCommands(connection).hdel(encodedKey, encodedFields));
	}

	@Override
	public CompletableFuture<Boolean> hasField(String key, String field) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		return this.executor.executeAsync("hash.hasField", true, encodedKey.length + encodedField.length,
				connection -> asyncCommands(connection).hexists(encodedKey, encodedField));
	}

	@Override
	public CompletableFuture<Long> size(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("hash.size", true, encodedKey.length,
				connection -> asyncCommands(connection).hlen(encodedKey));
	}

	@Override
	public CompletableFuture<Set<String>> fields(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("hash.fields", true, encodedKey.length,
					connection -> asyncCommands(connection).hkeys(encodedKey))
			.thenApply(raw -> {
				Set<String> result = new LinkedHashSet<>();
				for (byte[] field : raw) {
					result.add(LettuceStringOps.decodeUtf8(field));
				}
				return result;
			});
	}

	@Override
	public <T> CompletableFuture<List<T>> multiGet(String key, Collection<String> fields, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<byte[]> encodedFields = new ArrayList<>(fields.size());
		long estimated = encodedKey.length;
		for (String field : fields) {
			byte[] encodedField = LettuceStringOps.encodeUtf8(field);
			encodedFields.add(encodedField);
			estimated += encodedField.length;
		}
		long estimatedBytes = estimated;
		return this.executor
			.executeAsync("hash.multiGet", true, estimatedBytes,
					connection -> asyncCommands(connection).hmget(encodedKey, encodedFields.toArray(new byte[0][])))
			.thenApply(values -> {
				List<T> result = new ArrayList<>(values.size());
				for (KeyValue<byte[], byte[]> entry : values) {
					result.add(entry.hasValue() ? decodeValue(entry.getValue(), type) : null);
				}
				return result;
			});
	}

	@Override
	public CompletableFuture<Long> increment(String key, String field, long delta) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		return this.executor.executeAsync("hash.increment", false, encodedKey.length + encodedField.length,
				connection -> asyncCommands(connection).hincrby(encodedKey, encodedField, delta));
	}

}

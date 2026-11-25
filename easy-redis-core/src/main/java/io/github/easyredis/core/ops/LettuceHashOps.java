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

import io.lettuce.core.KeyValue;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.retry.RetryMatrix;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link HashOps}. Hash fields are plain UTF-8 strings; only values pass
 * through the serializer.
 *
 * @author Easy Redis contributors
 */
final class LettuceHashOps extends OpsSupport implements HashOps {

	LettuceHashOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public <T> T get(String key, String field, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		byte[] value = this.executor.execute("hash.get", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length + encodedField.length, keyDetail(key),
				connection -> syncCommands(connection).hget(encodedKey, encodedField));
		return decodeValue(value, type);
	}

	@Override
	public <T> Map<String, T> getAll(String key, Class<T> valueType) {
		byte[] encodedKey = encodeKey(key);
		Map<byte[], byte[]> raw = this.executor.execute("hash.getAll", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, connection -> syncCommands(connection).hgetall(encodedKey));
		Map<String, T> result = new LinkedHashMap<>();
		for (Map.Entry<byte[], byte[]> entry : raw.entrySet()) {
			result.put(LettuceStringOps.decodeUtf8(entry.getKey()), decodeValue(entry.getValue(), valueType));
		}
		return result;
	}

	@Override
	public void put(String key, String field, Object value) {
		enforceRequireTtl(key, "hash.put");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		byte[] encodedValue = encodeValue(value);
		this.executor.execute("hash.put", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedField.length + encodedValue.length, keyDetail(key), connection -> {
					syncCommands(connection).hset(encodedKey, encodedField, encodedValue);
					return null;
				});
	}

	@Override
	public boolean putIfAbsent(String key, String field, Object value) {
		enforceRequireTtl(key, "hash.putIfAbsent");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		byte[] encodedValue = encodeValue(value);
		return this.executor.execute("hash.putIfAbsent", RetryMatrix.CommandCategory.NX_OR_TTL_WRITE, false,
				encodedKey.length + encodedField.length + encodedValue.length,
				connection -> syncCommands(connection).hsetnx(encodedKey, encodedField, encodedValue));
	}

	@Override
	public void putAll(String key, Map<String, ?> fieldValues) {
		enforceRequireTtl(key, "hash.putAll");
		enforceBigCollection(key, "hash", fieldValues.size());
		byte[] encodedKey = encodeKey(key);
		Map<byte[], byte[]> encoded = new LinkedHashMap<>();
		for (Map.Entry<String, ?> entry : fieldValues.entrySet()) {
			encoded.put(LettuceStringOps.encodeUtf8(entry.getKey()), encodeValue(entry.getValue()));
		}
		this.executor.execute("hash.putAll", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encoded), connection -> {
					syncCommands(connection).hmset(encodedKey, encoded);
					return null;
				});
	}

	@Override
	public long delete(String key, String... fields) {
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedFields = encodeFields(fields);
		return this.executor.execute("hash.delete", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encodedFields), keyDetail(key),
				connection -> syncCommands(connection).hdel(encodedKey, encodedFields));
	}

	@Override
	public boolean hasField(String key, String field) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		return this.executor.execute("hash.hasField", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length + encodedField.length,
				connection -> syncCommands(connection).hexists(encodedKey, encodedField));
	}

	@Override
	public long size(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("hash.size", RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length,
				connection -> syncCommands(connection).hlen(encodedKey));
	}

	@Override
	public Set<String> fields(String key) {
		byte[] encodedKey = encodeKey(key);
		List<byte[]> raw = this.executor.execute("hash.fields", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, connection -> syncCommands(connection).hkeys(encodedKey));
		Set<String> result = new LinkedHashSet<>();
		for (byte[] field : raw) {
			result.add(LettuceStringOps.decodeUtf8(field));
		}
		return result;
	}

	@Override
	public <T> List<T> multiGet(String key, Collection<String> fields, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<byte[]> encodedFields = new ArrayList<>(fields.size());
		for (String field : fields) {
			encodedFields.add(LettuceStringOps.encodeUtf8(field));
		}
		List<KeyValue<byte[], byte[]>> values = this.executor.execute("hash.multiGet",
				RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length + totalBytes(encodedFields),
				connection -> syncCommands(connection).hmget(encodedKey, encodedFields.toArray(new byte[0][])));
		List<T> result = new ArrayList<>(values.size());
		for (KeyValue<byte[], byte[]> entry : values) {
			result.add(entry.hasValue() ? decodeValue(entry.getValue(), type) : null);
		}
		return result;
	}

	@Override
	public long increment(String key, String field, long delta) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedField = LettuceStringOps.encodeUtf8(field);
		return this.executor.execute("hash.increment", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedField.length,
				connection -> syncCommands(connection).hincrby(encodedKey, encodedField, delta));
	}

	private static byte[][] encodeFields(String[] fields) {
		byte[][] encoded = new byte[fields.length][];
		for (int i = 0; i < fields.length; i++) {
			encoded[i] = LettuceStringOps.encodeUtf8(fields[i]);
		}
		return encoded;
	}

	private static long totalBytes(Map<byte[], byte[]> values) {
		long total = 0;
		for (Map.Entry<byte[], byte[]> entry : values.entrySet()) {
			total += entry.getKey().length + entry.getValue().length;
		}
		return total;
	}

	private static long totalBytes(byte[]... values) {
		long total = 0;
		for (byte[] value : values) {
			total += value.length;
		}
		return total;
	}

	private static long totalBytes(Iterable<byte[]> values) {
		long total = 0;
		for (byte[] value : values) {
			total += value.length;
		}
		return total;
	}

}

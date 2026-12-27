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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.lettuce.core.KeyValue;
import io.lettuce.core.SetArgs;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.retry.RetryMatrix;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.serializer.TypeRef;

/**
 * Lettuce-backed {@link StringOps}.
 *
 * @author Easy Redis contributors
 */
final class LettuceStringOps extends OpsSupport implements StringOps {

	LettuceStringOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public <T> T get(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] value = this.executor.executeWithLogicalKey("string.get", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, key, connection -> syncCommands(connection).get(encodedKey));
		return decodeValue(value, type);
	}

	@Override
	public <T> T get(String key, TypeRef<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] value = this.executor.executeWithLogicalKey("string.get", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, key, connection -> syncCommands(connection).get(encodedKey));
		return decodeValue(value, type);
	}

	@Override
	public void set(String key, Object value) {
		enforceRequireTtl(key, "string.set");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		this.executor.executeWithLogicalKey("string.set", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedValue.length, key, connection -> {
					syncCommands(connection).set(encodedKey, encodedValue);
					return null;
				});
	}

	@Override
	public void set(String key, Object value, Duration ttl) {
		validateTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		this.executor.executeWithLogicalKey("string.set", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedValue.length, key, connection -> {
					syncCommands(connection).set(encodedKey, encodedValue, new SetArgs().px(ttl));
					return null;
				});
	}

	@Override
	public boolean setIfAbsent(String key, Object value) {
		enforceRequireTtl(key, "string.setIfAbsent");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		String result = this.executor.execute("string.setIfAbsent", RetryMatrix.CommandCategory.NX_OR_TTL_WRITE, false,
				encodedKey.length + encodedValue.length,
				connection -> syncCommands(connection).set(encodedKey, encodedValue, new SetArgs().nx()));
		return "OK".equalsIgnoreCase(result);
	}

	@Override
	public boolean setIfAbsent(String key, Object value, Duration ttl) {
		validateTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		String result = this.executor.execute("string.setIfAbsent", RetryMatrix.CommandCategory.NX_OR_TTL_WRITE, false,
				encodedKey.length + encodedValue.length,
				connection -> syncCommands(connection).set(encodedKey, encodedValue, new SetArgs().px(ttl).nx()));
		return "OK".equalsIgnoreCase(result);
	}

	@Override
	public boolean setIfPresent(String key, Object value, Duration ttl) {
		validateTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		SetArgs args = new SetArgs().xx();
		if (ttlPolicyKeepsExisting()) {
			args.keepttl();
		}
		else {
			args.px(ttl);
		}
		String result = this.executor.execute("string.setIfPresent", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedValue.length,
				connection -> syncCommands(connection).set(encodedKey, encodedValue, args));
		return "OK".equalsIgnoreCase(result);
	}

	@Override
	public <T> T getAndSet(String key, Object value, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		byte[] previous = this.executor.execute("string.getAndSet", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedValue.length,
				connection -> syncCommands(connection).getset(encodedKey, encodedValue));
		return decodeValue(previous, type);
	}

	@Override
	public <T> List<T> multiGet(Collection<String> keys, Class<T> type) {
		List<byte[]> encodedKeys = encodeKeys(keys);
		enforceSameSlot(encodedKeys);
		List<KeyValue<byte[], byte[]>> values = this.executor.execute("string.multiGet",
				RetryMatrix.CommandCategory.PLAIN_READ, true, totalBytes(encodedKeys),
				connection -> syncCommands(connection).mget(encodedKeys.toArray(new byte[0][])));
		List<T> result = new ArrayList<>(values.size());
		for (KeyValue<byte[], byte[]> entry : values) {
			result.add(entry.hasValue() ? decodeValue(entry.getValue(), type) : null);
		}
		return result;
	}

	@Override
	public void multiSet(Map<String, ?> keyValues) {
		LinkedHashMap<String, byte[]> encodedKeys = new LinkedHashMap<>();
		Map<String, byte[]> encodedValues = new LinkedHashMap<>();
		encodeMultiSetEntries(keyValues, encodedKeys, encodedValues);
		Map<byte[], byte[]> encoded = new LinkedHashMap<>();
		for (Map.Entry<String, byte[]> entry : encodedKeys.entrySet()) {
			encoded.put(entry.getValue(), encodedValues.get(entry.getKey()));
		}
		enforceSameSlot(encoded.keySet());
		this.executor.execute("string.multiSet", RetryMatrix.CommandCategory.PLAIN_WRITE, false, totalBytes(encoded),
				connection -> {
					syncCommands(connection).mset(encoded);
					return null;
				});
	}

	@Override
	public void multiSetAcrossSlots(Map<String, ?> keyValues) {
		LinkedHashMap<String, byte[]> encodedKeys = new LinkedHashMap<>();
		Map<String, byte[]> encodedValues = new LinkedHashMap<>();
		encodeMultiSetEntries(keyValues, encodedKeys, encodedValues);
		runSlotGroups(groupKeysBySlot(encodedKeys), group -> {
			Map<byte[], byte[]> batch = new LinkedHashMap<>();
			for (String logicalKey : group) {
				batch.put(encodedKeys.get(logicalKey), encodedValues.get(logicalKey));
			}
			this.executor.execute("string.multiSetAcrossSlots", RetryMatrix.CommandCategory.MULTI_KEY_SPLIT, false,
					totalBytes(batch), connection -> {
						syncCommands(connection).mset(batch);
						return null;
					});
			return group.size();
		});
	}

	private void encodeMultiSetEntries(Map<String, ?> keyValues, Map<String, byte[]> encodedKeys,
			Map<String, byte[]> encodedValues) {
		for (Map.Entry<String, ?> entry : keyValues.entrySet()) {
			byte[] encodedValue = encodeValue(entry.getValue());
			enforceBigString(entry.getKey(), encodedValue);
			encodedKeys.put(entry.getKey(), encodeKey(entry.getKey()));
			encodedValues.put(entry.getKey(), encodedValue);
		}
	}

	@Override
	public long increment(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("string.increment", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).incr(encodedKey));
	}

	@Override
	public long increment(String key, long delta) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("string.increment", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).incrby(encodedKey, delta));
	}

	@Override
	public double increment(String key, double delta) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("string.increment", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).incrbyfloat(encodedKey, delta));
	}

	@Override
	public long decrement(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("string.decrement", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).decr(encodedKey));
	}

	@Override
	public long decrement(String key, long delta) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("string.decrement", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).decrby(encodedKey, delta));
	}

	private boolean ttlPolicyKeepsExisting() {
		return ttlPolicy().getExistingTtl() == ExistingTtlMode.PRESERVE;
	}

	private static void validateTtl(Duration ttl) {
		if (ttl == null || ttl.isZero() || ttl.isNegative()) {
			throw new IllegalArgumentException("ttl must be a positive duration");
		}
	}

	private List<byte[]> encodeKeys(Collection<String> keys) {
		List<byte[]> encoded = new ArrayList<>(keys.size());
		for (String key : keys) {
			encoded.add(encodeKey(key));
		}
		return encoded;
	}

	private static long totalBytes(Collection<byte[]> values) {
		long total = 0;
		for (byte[] value : values) {
			total += value.length;
		}
		return total;
	}

	private static long totalBytes(Map<byte[], byte[]> values) {
		long total = 0;
		for (Map.Entry<byte[], byte[]> entry : values.entrySet()) {
			total += entry.getKey().length + entry.getValue().length;
		}
		return total;
	}

	static byte[] encodeUtf8(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

	static String decodeUtf8(byte[] value) {
		return new String(value, StandardCharsets.UTF_8);
	}

	static boolean utf8Equals(byte[] left, byte[] right) {
		return Arrays.equals(left, right);
	}

}

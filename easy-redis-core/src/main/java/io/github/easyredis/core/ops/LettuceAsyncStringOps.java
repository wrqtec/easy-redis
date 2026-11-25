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

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import io.lettuce.core.KeyValue;
import io.lettuce.core.SetArgs;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.serializer.TypeRef;

/**
 * Lettuce-backed {@link AsyncStringOps}. Async operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
final class LettuceAsyncStringOps extends OpsSupport implements AsyncStringOps {

	LettuceAsyncStringOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public <T> CompletableFuture<T> get(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("string.get", true, encodedKey.length,
					connection -> asyncCommands(connection).get(encodedKey))
			.thenApply(value -> decodeValue(value, type));
	}

	@Override
	public <T> CompletableFuture<T> get(String key, TypeRef<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("string.get", true, encodedKey.length,
					connection -> asyncCommands(connection).get(encodedKey))
			.thenApply(value -> decodeValue(value, type));
	}

	@Override
	public CompletableFuture<Void> set(String key, Object value) {
		enforceRequireTtl(key, "string.set");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		return this.executor.executeAsync("string.set", false, encodedKey.length + encodedValue.length,
				connection -> asyncCommands(connection).set(encodedKey, encodedValue).thenApply(ack -> null));
	}

	@Override
	public CompletableFuture<Void> set(String key, Object value, Duration ttl) {
		validateTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		return this.executor.executeAsync("string.set", false, encodedKey.length + encodedValue.length,
				connection -> asyncCommands(connection).set(encodedKey, encodedValue, new SetArgs().px(ttl))
					.thenApply(ack -> null));
	}

	@Override
	public CompletableFuture<Boolean> setIfAbsent(String key, Object value) {
		enforceRequireTtl(key, "string.setIfAbsent");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		return this.executor
			.executeAsync("string.setIfAbsent", false, encodedKey.length + encodedValue.length,
					connection -> asyncCommands(connection).set(encodedKey, encodedValue, new SetArgs().nx()))
			.thenApply(LettuceAsyncStringOps::isOk);
	}

	@Override
	public CompletableFuture<Boolean> setIfAbsent(String key, Object value, Duration ttl) {
		validateTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		return this.executor
			.executeAsync("string.setIfAbsent", false, encodedKey.length + encodedValue.length,
					connection -> asyncCommands(connection).set(encodedKey, encodedValue, new SetArgs().px(ttl).nx()))
			.thenApply(LettuceAsyncStringOps::isOk);
	}

	@Override
	public CompletableFuture<Boolean> setIfPresent(String key, Object value, Duration ttl) {
		validateTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		SetArgs args = new SetArgs().xx();
		if (ttlPolicy().getExistingTtl() == ExistingTtlMode.PRESERVE) {
			args.keepttl();
		}
		else {
			args.px(ttl);
		}
		return this.executor
			.executeAsync("string.setIfPresent", false, encodedKey.length + encodedValue.length,
					connection -> asyncCommands(connection).set(encodedKey, encodedValue, args))
			.thenApply(LettuceAsyncStringOps::isOk);
	}

	@Override
	public <T> CompletableFuture<T> getAndSet(String key, Object value, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		enforceBigString(key, encodedValue);
		return this.executor
			.executeAsync("string.getAndSet", false, encodedKey.length + encodedValue.length,
					connection -> asyncCommands(connection).getset(encodedKey, encodedValue))
			.thenApply(previous -> decodeValue(previous, type));
	}

	@Override
	public <T> CompletableFuture<List<T>> multiGet(Collection<String> keys, Class<T> type) {
		List<byte[]> encodedKeys = new ArrayList<>(keys.size());
		for (String key : keys) {
			encodedKeys.add(encodeKey(key));
		}
		enforceSameSlot(encodedKeys);
		return this.executor
			.executeAsync("string.multiGet", true, totalBytes(encodedKeys),
					connection -> asyncCommands(connection).mget(encodedKeys.toArray(new byte[0][])))
			.thenApply(values -> {
				List<T> result = new ArrayList<>(values.size());
				for (KeyValue<byte[], byte[]> entry : values) {
					result.add(entry.hasValue() ? decodeValue(entry.getValue(), type) : null);
				}
				return result;
			});
	}

	@Override
	public CompletableFuture<Void> multiSet(Map<String, ?> keyValues) {
		LinkedHashMap<String, byte[]> encodedKeys = new LinkedHashMap<>();
		Map<String, byte[]> encodedValues = new LinkedHashMap<>();
		encodeMultiSetEntries(keyValues, encodedKeys, encodedValues);
		Map<byte[], byte[]> encoded = new LinkedHashMap<>();
		for (Map.Entry<String, byte[]> entry : encodedKeys.entrySet()) {
			encoded.put(entry.getValue(), encodedValues.get(entry.getKey()));
		}
		enforceSameSlot(encoded.keySet());
		return this.executor.executeAsync("string.multiSet", false, totalBytes(encoded),
				connection -> asyncCommands(connection).mset(encoded).thenApply(ack -> null));
	}

	@Override
	public CompletableFuture<Void> multiSetAcrossSlots(Map<String, ?> keyValues) {
		LinkedHashMap<String, byte[]> encodedKeys = new LinkedHashMap<>();
		Map<String, byte[]> encodedValues = new LinkedHashMap<>();
		encodeMultiSetEntries(keyValues, encodedKeys, encodedValues);
		return runSlotGroupsAsync(groupKeysBySlot(encodedKeys), group -> {
			Map<byte[], byte[]> batch = new LinkedHashMap<>();
			for (String logicalKey : group) {
				batch.put(encodedKeys.get(logicalKey), encodedValues.get(logicalKey));
			}
			return this.executor.executeAsync("string.multiSetAcrossSlots", false, totalBytes(batch),
					connection -> asyncCommands(connection).mset(batch).thenApply(ack -> (long) group.size()));
		}).thenApply(count -> null);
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
	public CompletableFuture<Long> increment(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("string.increment", false, encodedKey.length,
				connection -> asyncCommands(connection).incr(encodedKey));
	}

	@Override
	public CompletableFuture<Long> increment(String key, long delta) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("string.increment", false, encodedKey.length,
				connection -> asyncCommands(connection).incrby(encodedKey, delta));
	}

	@Override
	public CompletableFuture<Double> increment(String key, double delta) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("string.increment", false, encodedKey.length,
				connection -> asyncCommands(connection).incrbyfloat(encodedKey, delta));
	}

	@Override
	public CompletableFuture<Long> decrement(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("string.decrement", false, encodedKey.length,
				connection -> asyncCommands(connection).decr(encodedKey));
	}

	@Override
	public CompletableFuture<Long> decrement(String key, long delta) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("string.decrement", false, encodedKey.length,
				connection -> asyncCommands(connection).decrby(encodedKey, delta));
	}

	private static boolean isOk(String result) {
		return "OK".equalsIgnoreCase(result);
	}

	private static void validateTtl(Duration ttl) {
		if (ttl == null || ttl.isZero() || ttl.isNegative()) {
			throw new IllegalArgumentException("ttl must be a positive duration");
		}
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

}

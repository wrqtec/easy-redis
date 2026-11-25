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
import java.util.List;
import java.util.concurrent.CompletableFuture;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link AsyncListOps}. Async operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
final class LettuceAsyncListOps extends OpsSupport implements AsyncListOps {

	LettuceAsyncListOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public CompletableFuture<Long> leftPush(String key, Object... values) {
		enforceRequireTtl(key, "list.leftPush");
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedValues = encodeValues(values);
		enforceBigCollection(key, "list", encodedValues.length);
		return this.executor.executeAsync("list.leftPush", false, encodedKey.length + totalBytes(encodedValues),
				connection -> asyncCommands(connection).lpush(encodedKey, encodedValues));
	}

	@Override
	public CompletableFuture<Long> rightPush(String key, Object... values) {
		enforceRequireTtl(key, "list.rightPush");
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedValues = encodeValues(values);
		enforceBigCollection(key, "list", encodedValues.length);
		return this.executor.executeAsync("list.rightPush", false, encodedKey.length + totalBytes(encodedValues),
				connection -> asyncCommands(connection).rpush(encodedKey, encodedValues));
	}

	@Override
	public <T> CompletableFuture<T> leftPop(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("list.leftPop", false, encodedKey.length,
					connection -> asyncCommands(connection).lpop(encodedKey))
			.thenApply(value -> decodeValue(value, type));
	}

	@Override
	public <T> CompletableFuture<T> rightPop(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("list.rightPop", false, encodedKey.length,
					connection -> asyncCommands(connection).rpop(encodedKey))
			.thenApply(value -> decodeValue(value, type));
	}

	@Override
	public <T> CompletableFuture<List<T>> range(String key, long start, long end, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("list.range", true, encodedKey.length,
					connection -> asyncCommands(connection).lrange(encodedKey, start, end))
			.thenApply(values -> {
				List<T> result = new ArrayList<>(values.size());
				for (byte[] value : values) {
					result.add(decodeValue(value, type));
				}
				return result;
			});
	}

	@Override
	public CompletableFuture<Long> size(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("list.size", true, encodedKey.length,
				connection -> asyncCommands(connection).llen(encodedKey));
	}

	@Override
	public <T> CompletableFuture<T> index(String key, long index, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("list.index", true, encodedKey.length,
					connection -> asyncCommands(connection).lindex(encodedKey, index))
			.thenApply(value -> decodeValue(value, type));
	}

	@Override
	public CompletableFuture<Void> set(String key, long index, Object value) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		return this.executor.executeAsync("list.set", false, encodedKey.length + encodedValue.length,
				connection -> asyncCommands(connection).lset(encodedKey, index, encodedValue).thenApply(ack -> null));
	}

	@Override
	public CompletableFuture<Long> remove(String key, long count, Object value) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		return this.executor.executeAsync("list.remove", false, encodedKey.length + encodedValue.length,
				connection -> asyncCommands(connection).lrem(encodedKey, count, encodedValue));
	}

	@Override
	public CompletableFuture<Void> trim(String key, long start, long end) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("list.trim", false, encodedKey.length,
				connection -> asyncCommands(connection).ltrim(encodedKey, start, end).thenApply(ack -> null));
	}

	private byte[][] encodeValues(Object[] values) {
		byte[][] encoded = new byte[values.length][];
		for (int i = 0; i < values.length; i++) {
			encoded[i] = encodeValue(values[i]);
		}
		return encoded;
	}

	private static long totalBytes(byte[]... values) {
		long total = 0;
		for (byte[] value : values) {
			total += value.length;
		}
		return total;
	}

}

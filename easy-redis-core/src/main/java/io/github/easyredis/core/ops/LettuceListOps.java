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
import java.util.List;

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
 * Lettuce-backed {@link ListOps}. Blocking pops run on the dedicated blocking command
 * pool, never on a regular connection.
 *
 * @author Easy Redis contributors
 */
final class LettuceListOps extends OpsSupport implements ListOps {

	LettuceListOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public long leftPush(String key, Object... values) {
		enforceRequireTtl(key, "list.leftPush");
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedValues = encodeValues(values);
		enforceBigCollection(key, "list", encodedValues.length);
		return this.executor.execute("list.leftPush", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encodedValues), keyDetail(key),
				connection -> syncCommands(connection).lpush(encodedKey, encodedValues));
	}

	@Override
	public long rightPush(String key, Object... values) {
		enforceRequireTtl(key, "list.rightPush");
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedValues = encodeValues(values);
		enforceBigCollection(key, "list", encodedValues.length);
		return this.executor.execute("list.rightPush", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encodedValues),
				connection -> syncCommands(connection).rpush(encodedKey, encodedValues));
	}

	@Override
	public <T> T leftPop(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] value = this.executor.execute("list.leftPop", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).lpop(encodedKey));
		return decodeValue(value, type);
	}

	@Override
	public <T> T rightPop(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] value = this.executor.execute("list.rightPop", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).rpop(encodedKey));
		return decodeValue(value, type);
	}

	@Override
	public <T> T blockingLeftPop(String key, Duration timeout, Class<T> type) {
		validateTimeout(timeout);
		byte[] encodedKey = encodeKey(key);
		double timeoutSeconds = timeout.toMillis() / 1000.0d;
		return this.executor.executeBlocking("list.blockingLeftPop", timeout, connection -> {
			KeyValue<byte[], byte[]> popped = syncCommands(connection).blpop(timeoutSeconds, encodedKey);
			return popped != null && popped.hasValue() ? decodeValue(popped.getValue(), type) : null;
		});
	}

	@Override
	public <T> T blockingRightPop(String key, Duration timeout, Class<T> type) {
		validateTimeout(timeout);
		byte[] encodedKey = encodeKey(key);
		double timeoutSeconds = timeout.toMillis() / 1000.0d;
		return this.executor.executeBlocking("list.blockingRightPop", timeout, connection -> {
			KeyValue<byte[], byte[]> popped = syncCommands(connection).brpop(timeoutSeconds, encodedKey);
			return popped != null && popped.hasValue() ? decodeValue(popped.getValue(), type) : null;
		});
	}

	@Override
	public <T> List<T> range(String key, long start, long end, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<byte[]> values = this.executor.execute("list.range", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, keyDetail(key),
				connection -> syncCommands(connection).lrange(encodedKey, start, end));
		List<T> result = new ArrayList<>(values.size());
		for (byte[] value : values) {
			result.add(decodeValue(value, type));
		}
		return result;
	}

	@Override
	public long size(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("list.size", RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length,
				connection -> syncCommands(connection).llen(encodedKey));
	}

	@Override
	public <T> T index(String key, long index, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] value = this.executor.execute("list.index", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, connection -> syncCommands(connection).lindex(encodedKey, index));
		return decodeValue(value, type);
	}

	@Override
	public void set(String key, long index, Object value) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		this.executor.execute("list.set", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedValue.length, connection -> {
					syncCommands(connection).lset(encodedKey, index, encodedValue);
					return null;
				});
	}

	@Override
	public long remove(String key, long count, Object value) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		return this.executor.execute("list.remove", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedValue.length,
				connection -> syncCommands(connection).lrem(encodedKey, count, encodedValue));
	}

	@Override
	public void trim(String key, long start, long end) {
		byte[] encodedKey = encodeKey(key);
		this.executor.execute("list.trim", RetryMatrix.CommandCategory.PLAIN_WRITE, false, encodedKey.length,
				connection -> {
					syncCommands(connection).ltrim(encodedKey, start, end);
					return null;
				});
	}

	private static void validateTimeout(Duration timeout) {
		if (timeout == null || timeout.isZero() || timeout.isNegative()) {
			throw new IllegalArgumentException("timeout must be a positive duration");
		}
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

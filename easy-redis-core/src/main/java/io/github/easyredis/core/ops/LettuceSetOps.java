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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.lettuce.core.cluster.SlotHash;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.retry.RetryMatrix;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link SetOps}. Multi-key set algebra ({@code SINTER}/{@code SUNION}/
 * {@code SDIFF}) never auto-splits: in cluster mode all keys must hash to the same slot
 * regardless of the cross-slot policy, because a partial result set is meaningless.
 *
 * @author Easy Redis contributors
 */
final class LettuceSetOps extends OpsSupport implements SetOps {

	LettuceSetOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public long add(String key, Object... values) {
		enforceRequireTtl(key, "set.add");
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedValues = encodeValues(values);
		enforceBigCollection(key, "set", encodedValues.length);
		return this.executor.execute("set.add", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encodedValues), keyDetail(key),
				connection -> syncCommands(connection).sadd(encodedKey, encodedValues));
	}

	@Override
	public long remove(String key, Object... values) {
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedValues = encodeValues(values);
		return this.executor.execute("set.remove", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encodedValues),
				connection -> syncCommands(connection).srem(encodedKey, encodedValues));
	}

	@Override
	public <T> Set<T> members(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		Set<byte[]> values = this.executor.execute("set.members", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, keyDetail(key), connection -> syncCommands(connection).smembers(encodedKey));
		return decodeAll(values, type);
	}

	@Override
	public boolean isMember(String key, Object value) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedValue = encodeValue(value);
		return this.executor.execute("set.isMember", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length + encodedValue.length,
				connection -> syncCommands(connection).sismember(encodedKey, encodedValue));
	}

	@Override
	public long size(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("set.size", RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length,
				connection -> syncCommands(connection).scard(encodedKey));
	}

	@Override
	public <T> T pop(String key, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		byte[] value = this.executor.execute("set.pop", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).spop(encodedKey));
		return decodeValue(value, type);
	}

	@Override
	public <T> List<T> randomMembers(String key, long count, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<byte[]> values = this.executor.execute("set.randomMembers", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, connection -> syncCommands(connection).srandmember(encodedKey, count));
		List<T> result = new ArrayList<>(values.size());
		for (byte[] value : values) {
			result.add(decodeValue(value, type));
		}
		return result;
	}

	@Override
	public <T> Set<T> intersect(String key, List<String> otherKeys, Class<T> type) {
		byte[][] encodedKeys = encodeAllKeys(key, otherKeys);
		enforceAlwaysSameSlot(encodedKeys);
		Set<byte[]> values = this.executor.execute("set.intersect", RetryMatrix.CommandCategory.PLAIN_READ, true,
				totalBytes(encodedKeys), connection -> syncCommands(connection).sinter(encodedKeys));
		return decodeAll(values, type);
	}

	@Override
	public <T> Set<T> union(String key, List<String> otherKeys, Class<T> type) {
		byte[][] encodedKeys = encodeAllKeys(key, otherKeys);
		enforceAlwaysSameSlot(encodedKeys);
		Set<byte[]> values = this.executor.execute("set.union", RetryMatrix.CommandCategory.PLAIN_READ, true,
				totalBytes(encodedKeys), connection -> syncCommands(connection).sunion(encodedKeys));
		return decodeAll(values, type);
	}

	@Override
	public <T> Set<T> difference(String key, List<String> otherKeys, Class<T> type) {
		byte[][] encodedKeys = encodeAllKeys(key, otherKeys);
		enforceAlwaysSameSlot(encodedKeys);
		Set<byte[]> values = this.executor.execute("set.difference", RetryMatrix.CommandCategory.PLAIN_READ, true,
				totalBytes(encodedKeys), connection -> syncCommands(connection).sdiff(encodedKeys));
		return decodeAll(values, type);
	}

	private byte[][] encodeAllKeys(String key, List<String> otherKeys) {
		byte[][] encoded = new byte[otherKeys.size() + 1][];
		encoded[0] = encodeKey(key);
		for (int i = 0; i < otherKeys.size(); i++) {
			encoded[i + 1] = encodeKey(otherKeys.get(i));
		}
		return encoded;
	}

	private void enforceAlwaysSameSlot(byte[][] encodedKeys) {
		if (mode() != RedisMode.CLUSTER) {
			return;
		}
		Set<Integer> slots = new LinkedHashSet<>();
		for (byte[] encodedKey : encodedKeys) {
			slots.add(SlotHash.getSlot(encodedKey));
			if (slots.size() > 1) {
				throw new CrossSlotException(instanceName(), slots, encodedKeys.length);
			}
		}
	}

	private <T> Set<T> decodeAll(Set<byte[]> values, Class<T> type) {
		Set<T> result = new LinkedHashSet<>();
		for (byte[] value : values) {
			result.add(decodeValue(value, type));
		}
		return result;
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

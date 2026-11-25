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
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

import io.lettuce.core.api.sync.RedisCommands;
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
 * Lettuce-backed {@link KeyOps}. Multi-key {@code DEL}/{@code EXISTS}/{@code TOUCH} honor
 * the cross-slot policy: {@code STRICT} fails fast on a cross-slot batch, while
 * {@code AUTO} splits the batch per hash slot and sums the per-group results. Split
 * groups are applied sequentially and never replayed: when a middle group fails, a
 * {@link io.github.easyredis.core.exception.PartialMultiKeyException} reports the already
 * applied, failed and not-sent keys, mirroring {@code deleteAcrossSlots}. {@code RENAME}
 * never auto-splits: in cluster mode both keys must hash to the same slot regardless of
 * the policy. {@code KEYS} is deliberately not exposed.
 *
 * @author Easy Redis contributors
 */
final class LettuceKeyOps extends OpsSupport implements KeyOps {

	LettuceKeyOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public long delete(String... keys) {
		byte[][] encodedKeys = encodeKeys(keys);
		if (shouldSplitBySlot()) {
			return executeSplitBySlot("key.delete", false, keys, RedisCommands::del);
		}
		enforceSameSlot(Arrays.asList(encodedKeys));
		return this.executor.execute("key.delete", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				totalBytes(encodedKeys), keyDetail(keys.length == 1 ? keys[0] : null),
				connection -> syncCommands(connection).del(encodedKeys));
	}

	@Override
	public long deleteAcrossSlots(Collection<String> keys) {
		LinkedHashMap<String, byte[]> encodedKeys = new LinkedHashMap<>();
		for (String key : keys) {
			encodedKeys.put(key, encodeKey(key));
		}
		return runSlotGroups(groupKeysBySlot(encodedKeys), group -> {
			byte[][] groupKeys = group.stream().map(encodedKeys::get).toArray(byte[][]::new);
			return this.executor.execute("key.deleteAcrossSlots", RetryMatrix.CommandCategory.MULTI_KEY_SPLIT, false,
					totalBytes(groupKeys), connection -> syncCommands(connection).del(groupKeys));
		});
	}

	@Override
	public long exists(String... keys) {
		byte[][] encodedKeys = encodeKeys(keys);
		if (shouldSplitBySlot()) {
			return executeSplitBySlot("key.exists", true, keys, RedisCommands::exists);
		}
		enforceSameSlot(Arrays.asList(encodedKeys));
		return this.executor.execute("key.exists", RetryMatrix.CommandCategory.PLAIN_READ, true,
				totalBytes(encodedKeys), connection -> syncCommands(connection).exists(encodedKeys));
	}

	@Override
	public boolean expire(String key, Duration ttl) {
		validateTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		long seconds = Math.max(1L, (ttl.toMillis() + 999L) / 1000L);
		return this.executor.execute("key.expire", RetryMatrix.CommandCategory.NX_OR_TTL_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).expire(encodedKey, seconds));
	}

	@Override
	public KeyTtl timeToLive(String key) {
		byte[] encodedKey = encodeKey(key);
		Long milliseconds = this.executor.execute("key.timeToLive", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, keyDetail(key), connection -> syncCommands(connection).pttl(encodedKey));
		if (milliseconds == null || milliseconds == -2L) {
			return KeyTtl.missing();
		}
		if (milliseconds < 0) {
			return KeyTtl.persistent();
		}
		return KeyTtl.expiring(Duration.ofMillis(milliseconds));
	}

	@Override
	public boolean persist(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("key.persist", RetryMatrix.CommandCategory.NX_OR_TTL_WRITE, false,
				encodedKey.length, connection -> syncCommands(connection).persist(encodedKey));
	}

	@Override
	public String type(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("key.type", RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length,
				connection -> syncCommands(connection).type(encodedKey));
	}

	@Override
	public void rename(String key, String newKey) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedNewKey = encodeKey(newKey);
		enforceAlwaysSameSlot(encodedKey, encodedNewKey);
		this.executor.execute("key.rename", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedNewKey.length, connection -> {
					syncCommands(connection).rename(encodedKey, encodedNewKey);
					return null;
				});
	}

	@Override
	public long touch(String... keys) {
		byte[][] encodedKeys = encodeKeys(keys);
		if (shouldSplitBySlot()) {
			return executeSplitBySlot("key.touch", false, keys, RedisCommands::touch);
		}
		enforceSameSlot(Arrays.asList(encodedKeys));
		return this.executor.execute("key.touch", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				totalBytes(encodedKeys), connection -> syncCommands(connection).touch(encodedKeys));
	}

	private boolean shouldSplitBySlot() {
		return mode() == RedisMode.CLUSTER && crossSlotPolicy() == CrossSlotPolicy.AUTO;
	}

	private long executeSplitBySlot(String op, boolean readOnly, String[] keys, SlotGroupCommand command) {
		LinkedHashMap<String, byte[]> encodedKeys = new LinkedHashMap<>();
		for (String key : keys) {
			encodedKeys.put(key, encodeKey(key));
		}
		return runSlotGroups(groupKeysBySlot(encodedKeys), group -> {
			byte[][] groupKeys = group.stream().map(encodedKeys::get).toArray(byte[][]::new);
			return this.executor.execute(op, RetryMatrix.CommandCategory.MULTI_KEY_SPLIT, readOnly,
					totalBytes(groupKeys), connection -> command.apply(syncCommands(connection), groupKeys));
		});
	}

	private void enforceAlwaysSameSlot(byte[]... encodedKeys) {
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

	private byte[][] encodeKeys(String[] keys) {
		byte[][] encoded = new byte[keys.length][];
		for (int i = 0; i < keys.length; i++) {
			encoded[i] = encodeKey(keys[i]);
		}
		return encoded;
	}

	private static void validateTtl(Duration ttl) {
		if (ttl == null || ttl.isZero() || ttl.isNegative()) {
			throw new IllegalArgumentException("ttl must be a positive duration");
		}
	}

	private static long totalBytes(byte[]... values) {
		long total = 0;
		for (byte[] value : values) {
			total += value.length;
		}
		return total;
	}

	private interface SlotGroupCommand {

		long apply(RedisCommands<byte[], byte[]> commands, byte[][] keys);

	}

}

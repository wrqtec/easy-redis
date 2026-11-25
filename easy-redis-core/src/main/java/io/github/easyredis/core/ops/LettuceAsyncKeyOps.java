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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.cluster.SlotHash;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link AsyncKeyOps}. Async operations never auto-retry. Multi-key
 * {@code DEL}/{@code EXISTS}/{@code TOUCH} honor the cross-slot policy: {@code STRICT}
 * fails fast on a cross-slot batch, while {@code AUTO} splits the batch per hash slot and
 * sums the per-group results. Split groups are applied sequentially and never replayed:
 * when a middle group fails, the future completes exceptionally with a
 * {@link io.github.easyredis.core.exception.PartialMultiKeyException} reporting the
 * already applied, failed and not-sent keys, mirroring {@code deleteAcrossSlots}.
 * {@code RENAME} never auto-splits: in cluster mode both keys must hash to the same slot
 * regardless of the policy.
 *
 * @author Easy Redis contributors
 */
final class LettuceAsyncKeyOps extends OpsSupport implements AsyncKeyOps {

	LettuceAsyncKeyOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public CompletableFuture<Long> delete(String... keys) {
		byte[][] encodedKeys = encodeKeys(keys);
		if (shouldSplitBySlot()) {
			return executeSplitBySlot("key.delete", false, keys, RedisAsyncCommands::del);
		}
		enforceSameSlot(Arrays.asList(encodedKeys));
		return this.executor.executeAsync("key.delete", false, totalBytes(encodedKeys),
				connection -> asyncCommands(connection).del(encodedKeys));
	}

	@Override
	public CompletableFuture<Long> deleteAcrossSlots(Collection<String> keys) {
		LinkedHashMap<String, byte[]> encodedKeys = new LinkedHashMap<>();
		for (String key : keys) {
			encodedKeys.put(key, encodeKey(key));
		}
		return runSlotGroupsAsync(groupKeysBySlot(encodedKeys), group -> {
			byte[][] groupKeys = group.stream().map(encodedKeys::get).toArray(byte[][]::new);
			return this.executor.executeAsync("key.deleteAcrossSlots", false, totalBytes(groupKeys),
					connection -> asyncCommands(connection).del(groupKeys));
		});
	}

	@Override
	public CompletableFuture<Long> exists(String... keys) {
		byte[][] encodedKeys = encodeKeys(keys);
		if (shouldSplitBySlot()) {
			return executeSplitBySlot("key.exists", true, keys, RedisAsyncCommands::exists);
		}
		enforceSameSlot(Arrays.asList(encodedKeys));
		return this.executor.executeAsync("key.exists", true, totalBytes(encodedKeys),
				connection -> asyncCommands(connection).exists(encodedKeys));
	}

	@Override
	public CompletableFuture<Boolean> expire(String key, Duration ttl) {
		validateTtl(ttl);
		byte[] encodedKey = encodeKey(key);
		long seconds = Math.max(1L, (ttl.toMillis() + 999L) / 1000L);
		return this.executor.executeAsync("key.expire", false, encodedKey.length,
				connection -> asyncCommands(connection).expire(encodedKey, seconds));
	}

	@Override
	public CompletableFuture<KeyTtl> timeToLive(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("key.timeToLive", true, encodedKey.length,
					connection -> asyncCommands(connection).pttl(encodedKey))
			.thenApply(milliseconds -> {
				if (milliseconds == null || milliseconds == -2L) {
					return KeyTtl.missing();
				}
				if (milliseconds < 0) {
					return KeyTtl.persistent();
				}
				return KeyTtl.expiring(Duration.ofMillis(milliseconds));
			});
	}

	@Override
	public CompletableFuture<Boolean> persist(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("key.persist", false, encodedKey.length,
				connection -> asyncCommands(connection).persist(encodedKey));
	}

	@Override
	public CompletableFuture<String> type(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("key.type", true, encodedKey.length,
				connection -> asyncCommands(connection).type(encodedKey));
	}

	@Override
	public CompletableFuture<Void> rename(String key, String newKey) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedNewKey = encodeKey(newKey);
		enforceAlwaysSameSlot(encodedKey, encodedNewKey);
		return this.executor.executeAsync("key.rename", false, encodedKey.length + encodedNewKey.length,
				connection -> asyncCommands(connection).rename(encodedKey, encodedNewKey).thenApply(ack -> null));
	}

	@Override
	public CompletableFuture<Long> touch(String... keys) {
		byte[][] encodedKeys = encodeKeys(keys);
		if (shouldSplitBySlot()) {
			return executeSplitBySlot("key.touch", false, keys, RedisAsyncCommands::touch);
		}
		enforceSameSlot(Arrays.asList(encodedKeys));
		return this.executor.executeAsync("key.touch", false, totalBytes(encodedKeys),
				connection -> asyncCommands(connection).touch(encodedKeys));
	}

	private boolean shouldSplitBySlot() {
		return mode() == RedisMode.CLUSTER && crossSlotPolicy() == CrossSlotPolicy.AUTO;
	}

	private CompletableFuture<Long> executeSplitBySlot(String op, boolean readOnly, String[] keys,
			AsyncSlotGroupCommand command) {
		LinkedHashMap<String, byte[]> encodedKeys = new LinkedHashMap<>();
		for (String key : keys) {
			encodedKeys.put(key, encodeKey(key));
		}
		return runSlotGroupsAsync(groupKeysBySlot(encodedKeys), group -> {
			byte[][] groupKeys = group.stream().map(encodedKeys::get).toArray(byte[][]::new);
			return this.executor.executeAsync(op, readOnly, totalBytes(groupKeys),
					connection -> command.apply(asyncCommands(connection), groupKeys));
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

	private interface AsyncSlotGroupCommand {

		CompletionStage<Long> apply(RedisAsyncCommands<byte[], byte[]> commands, byte[][] keys);

	}

}

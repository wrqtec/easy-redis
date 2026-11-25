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

import java.util.LinkedHashSet;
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
 * Lettuce-backed {@link HyperLogLogOps}. Multi-key operations ({@code PFCOUNT} with
 * several keys, {@code PFMERGE}) never auto-split: in cluster mode all keys must hash to
 * the same slot regardless of the cross-slot policy, because the server computes a single
 * cardinality across all of them.
 *
 * @author Easy Redis contributors
 */
final class LettuceHyperLogLogOps extends OpsSupport implements HyperLogLogOps {

	LettuceHyperLogLogOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public boolean add(String key, Object... elements) {
		enforceRequireTtl(key, "hll.add");
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedElements = encodeValues(elements);
		Long changed = this.executor.execute("hll.add", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encodedElements), keyDetail(key),
				connection -> syncCommands(connection).pfadd(encodedKey, encodedElements));
		return changed != null && changed > 0;
	}

	@Override
	public long count(String... keys) {
		byte[][] encodedKeys = encodeKeys(keys);
		enforceAlwaysSameSlot(encodedKeys);
		return this.executor.execute("hll.count", RetryMatrix.CommandCategory.PLAIN_READ, true, totalBytes(encodedKeys),
				connection -> syncCommands(connection).pfcount(encodedKeys));
	}

	@Override
	public void merge(String destination, String... sourceKeys) {
		enforceRequireTtl(destination, "hll.merge");
		byte[] encodedDestination = encodeKey(destination);
		byte[][] encodedSources = encodeKeys(sourceKeys);
		byte[][] allKeys = new byte[encodedSources.length + 1][];
		allKeys[0] = encodedDestination;
		System.arraycopy(encodedSources, 0, allKeys, 1, encodedSources.length);
		enforceAlwaysSameSlot(allKeys);
		this.executor.execute("hll.merge", RetryMatrix.CommandCategory.PLAIN_WRITE, false, totalBytes(allKeys),
				connection -> {
					syncCommands(connection).pfmerge(encodedDestination, encodedSources);
					return null;
				});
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

	private byte[][] encodeKeys(String[] keys) {
		byte[][] encoded = new byte[keys.length][];
		for (int i = 0; i < keys.length; i++) {
			encoded[i] = encodeKey(keys[i]);
		}
		return encoded;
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

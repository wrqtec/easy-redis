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
 * Lettuce-backed {@link AsyncZSetOps}. Async operations never auto-retry. Score range
 * bounds use the Redis range syntax ({@code "[1"} inclusive, {@code "(1"} exclusive,
 * {@code -inf}/{@code +inf}) and are forwarded to the server unchanged.
 *
 * @author Easy Redis contributors
 */
final class LettuceAsyncZSetOps extends OpsSupport implements AsyncZSetOps {

	LettuceAsyncZSetOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public CompletableFuture<Boolean> add(String key, Object member, double score) {
		enforceRequireTtl(key, "zset.add");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor
			.executeAsync("zset.add", false, encodedKey.length + encodedMember.length,
					connection -> asyncCommands(connection).zadd(encodedKey, score, encodedMember))
			.thenApply(added -> added != null && added > 0);
	}

	@Override
	public CompletableFuture<Long> addAll(String key, List<ScoredValue<Object>> members) {
		enforceRequireTtl(key, "zset.addAll");
		enforceBigCollection(key, "zset", members.size());
		byte[] encodedKey = encodeKey(key);
		io.lettuce.core.ScoredValue<byte[]>[] scoredValues = toLettuceScoredValues(members);
		return this.executor.executeAsync("zset.addAll", false, encodedKey.length + totalBytes(scoredValues),
				connection -> asyncCommands(connection).zadd(encodedKey, scoredValues));
	}

	@Override
	public CompletableFuture<Double> incrementScore(String key, Object member, double delta) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor.executeAsync("zset.incrementScore", false, encodedKey.length + encodedMember.length,
				connection -> asyncCommands(connection).zincrby(encodedKey, delta, encodedMember));
	}

	@Override
	public CompletableFuture<Double> score(String key, Object member) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor.executeAsync("zset.score", true, encodedKey.length + encodedMember.length,
				connection -> asyncCommands(connection).zscore(encodedKey, encodedMember));
	}

	@Override
	public <T> CompletableFuture<List<T>> range(String key, long start, long end, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("zset.range", true, encodedKey.length,
					connection -> asyncCommands(connection).zrange(encodedKey, start, end))
			.thenApply(values -> decodeAll(values, type));
	}

	@Override
	public <T> CompletableFuture<List<ScoredValue<T>>> rangeWithScores(String key, long start, long end,
			Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("zset.rangeWithScores", true, encodedKey.length,
					connection -> asyncCommands(connection).zrangeWithScores(encodedKey, start, end))
			.thenApply(values -> {
				List<ScoredValue<T>> result = new ArrayList<>(values.size());
				for (io.lettuce.core.ScoredValue<byte[]> value : values) {
					result.add(ScoredValue.of(decodeValue(value.getValue(), type), value.getScore()));
				}
				return result;
			});
	}

	@Override
	public <T> CompletableFuture<List<T>> reverseRange(String key, long start, long end, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("zset.reverseRange", true, encodedKey.length,
					connection -> asyncCommands(connection).zrevrange(encodedKey, start, end))
			.thenApply(values -> decodeAll(values, type));
	}

	@Override
	public <T> CompletableFuture<List<T>> rangeByScore(String key, String minScore, String maxScore, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor
			.executeAsync("zset.rangeByScore", true, encodedKey.length,
					connection -> asyncCommands(connection).zrangebyscore(encodedKey, minScore, maxScore))
			.thenApply(values -> decodeAll(values, type));
	}

	@Override
	public CompletableFuture<Long> remove(String key, Object... members) {
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedMembers = encodeValues(members);
		return this.executor.executeAsync("zset.remove", false, encodedKey.length + totalBytes(encodedMembers),
				connection -> asyncCommands(connection).zrem(encodedKey, encodedMembers));
	}

	@Override
	public CompletableFuture<Long> size(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("zset.size", true, encodedKey.length,
				connection -> asyncCommands(connection).zcard(encodedKey));
	}

	@Override
	public CompletableFuture<Long> rank(String key, Object member) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor.executeAsync("zset.rank", true, encodedKey.length + encodedMember.length,
				connection -> asyncCommands(connection).zrank(encodedKey, encodedMember));
	}

	@Override
	public CompletableFuture<Long> count(String key, String minScore, String maxScore) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("zset.count", true, encodedKey.length,
				connection -> asyncCommands(connection).zcount(encodedKey, minScore, maxScore));
	}

	@SuppressWarnings("unchecked")
	private io.lettuce.core.ScoredValue<byte[]>[] toLettuceScoredValues(List<ScoredValue<Object>> members) {
		io.lettuce.core.ScoredValue<byte[]>[] scoredValues = new io.lettuce.core.ScoredValue[members.size()];
		for (int i = 0; i < members.size(); i++) {
			ScoredValue<Object> member = members.get(i);
			scoredValues[i] = io.lettuce.core.ScoredValue.just(member.getScore(), encodeValue(member.getValue()));
		}
		return scoredValues;
	}

	private <T> List<T> decodeAll(List<byte[]> values, Class<T> type) {
		List<T> result = new ArrayList<>(values.size());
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

	private static long totalBytes(io.lettuce.core.ScoredValue<byte[]>... values) {
		long total = 0;
		for (io.lettuce.core.ScoredValue<byte[]> value : values) {
			total += value.getValue().length;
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

}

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

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.retry.RetryMatrix;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link ZSetOps}. Score range bounds use the Redis range syntax
 * ({@code "[1"} inclusive, {@code "(1"} exclusive, {@code -inf}/{@code +inf}) and are
 * forwarded to the server unchanged.
 *
 * @author Easy Redis contributors
 */
final class LettuceZSetOps extends OpsSupport implements ZSetOps {

	LettuceZSetOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public boolean add(String key, Object member, double score) {
		enforceRequireTtl(key, "zset.add");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		Long added = this.executor.execute("zset.add", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedMember.length, keyDetail(key),
				connection -> syncCommands(connection).zadd(encodedKey, score, encodedMember));
		return added != null && added > 0;
	}

	@Override
	public long addAll(String key, List<ScoredValue<Object>> members) {
		enforceRequireTtl(key, "zset.addAll");
		enforceBigCollection(key, "zset", members.size());
		byte[] encodedKey = encodeKey(key);
		io.lettuce.core.ScoredValue<byte[]>[] scoredValues = toLettuceScoredValues(members);
		return this.executor.execute("zset.addAll", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(scoredValues),
				connection -> syncCommands(connection).zadd(encodedKey, scoredValues));
	}

	@Override
	public double incrementScore(String key, Object member, double delta) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor.execute("zset.incrementScore", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedMember.length,
				connection -> syncCommands(connection).zincrby(encodedKey, delta, encodedMember));
	}

	@Override
	public Double score(String key, Object member) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor.execute("zset.score", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length + encodedMember.length,
				connection -> syncCommands(connection).zscore(encodedKey, encodedMember));
	}

	@Override
	public <T> List<T> range(String key, long start, long end, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<byte[]> values = this.executor.execute("zset.range", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, keyDetail(key),
				connection -> syncCommands(connection).zrange(encodedKey, start, end));
		return decodeAll(values, type);
	}

	@Override
	public <T> List<ScoredValue<T>> rangeWithScores(String key, long start, long end, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<io.lettuce.core.ScoredValue<byte[]>> values = this.executor.execute("zset.rangeWithScores",
				RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length,
				connection -> syncCommands(connection).zrangeWithScores(encodedKey, start, end));
		List<ScoredValue<T>> result = new ArrayList<>(values.size());
		for (io.lettuce.core.ScoredValue<byte[]> value : values) {
			result.add(ScoredValue.of(decodeValue(value.getValue(), type), value.getScore()));
		}
		return result;
	}

	@Override
	public <T> List<T> reverseRange(String key, long start, long end, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<byte[]> values = this.executor.execute("zset.reverseRange", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length, connection -> syncCommands(connection).zrevrange(encodedKey, start, end));
		return decodeAll(values, type);
	}

	@Override
	public <T> List<T> rangeByScore(String key, String minScore, String maxScore, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<byte[]> values = this.executor.execute("zset.rangeByScore", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length,
				connection -> syncCommands(connection).zrangebyscore(encodedKey, minScore, maxScore));
		return decodeAll(values, type);
	}

	@Override
	public long remove(String key, Object... members) {
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedMembers = encodeValues(members);
		return this.executor.execute("zset.remove", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encodedMembers),
				connection -> syncCommands(connection).zrem(encodedKey, encodedMembers));
	}

	@Override
	public long size(String key) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("zset.size", RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length,
				connection -> syncCommands(connection).zcard(encodedKey));
	}

	@Override
	public Long rank(String key, Object member) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor.execute("zset.rank", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length + encodedMember.length,
				connection -> syncCommands(connection).zrank(encodedKey, encodedMember));
	}

	@Override
	public long count(String key, String minScore, String maxScore) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.execute("zset.count", RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length,
				connection -> syncCommands(connection).zcount(encodedKey, minScore, maxScore));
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

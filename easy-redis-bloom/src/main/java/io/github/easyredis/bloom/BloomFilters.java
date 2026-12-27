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
package io.github.easyredis.bloom;

import java.time.Duration;

import io.github.easyredis.core.ops.EasyRedisClient;

/** Factory for persistent Redis Bloom filters. */
public final class BloomFilters {

	private BloomFilters() {
	}

	public static BloomFilter open(EasyRedisClient client, String name, BloomFilterSettings settings) {
		if (client == null) {
			throw new BloomUsageException("client must not be null");
		}
		if (name == null || name.trim().isEmpty()) {
			throw new BloomUsageException("name must not be blank");
		}
		if (settings == null) {
			throw new BloomUsageException("settings must not be null");
		}
		return new RedisBloomFilter(client, name, settings);
	}

	/**
	 * Create a resumable online rebuild controller for an existing filter.
	 * @param filter current Bloom filter
	 * @param expectedInsertions target expected unique insertions
	 * @param falsePositiveProbability target false-positive probability
	 * @param readGrace time allowed for old readers to finish after CAS
	 * @return rebuild controller; all steps can be recovered from persisted state
	 */
	public static BloomFilterRebuild rebuild(BloomFilter filter, long expectedInsertions,
			double falsePositiveProbability, Duration readGrace) {
		if (!(filter instanceof RedisBloomFilter)) {
			throw new BloomUsageException("rebuild requires a Redis Bloom filter created by this module");
		}
		if (readGrace == null || readGrace.isZero() || readGrace.isNegative()) {
			throw new BloomUsageException("readGrace must be positive");
		}
		// Settings performs the shared capacity/probability validation.
		BloomFilterSettings.of(expectedInsertions, falsePositiveProbability);
		return new RedisBloomFilterRebuild((RedisBloomFilter) filter, expectedInsertions, falsePositiveProbability,
				readGrace);
	}

}

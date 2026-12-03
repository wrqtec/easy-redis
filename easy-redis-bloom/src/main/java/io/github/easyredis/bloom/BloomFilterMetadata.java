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

/** Persisted mathematical and version parameters used to interpret a bitmap. */
public final class BloomFilterMetadata {

	static final String HASH_ALGORITHM = "SHA-256";

	static final long HASH_VERSION = 1;

	static final long MAX_BITS = 1L << 32;

	private static final double LN_2 = Math.log(2);

	private final long expectedInsertions;

	private final double falsePositiveProbability;

	private final long numBits;

	private final int numHashFunctions;

	private final long generation;

	BloomFilterMetadata(BloomFilterSettings settings) {
		this.expectedInsertions = settings.getExpectedInsertions();
		this.falsePositiveProbability = settings.getFalsePositiveProbability();
		this.generation = settings.getGeneration();
		double rawBits = -this.expectedInsertions * Math.log(this.falsePositiveProbability) / (LN_2 * LN_2);
		if (!Double.isFinite(rawBits) || rawBits <= 0 || rawBits > MAX_BITS) {
			throw new BloomUsageException("expectedInsertions and falsePositiveProbability exceed Redis bitmap bounds");
		}
		this.numBits = Math.max(1, (long) Math.ceil(rawBits));
		double rawHashes = (this.numBits / (double) this.expectedInsertions) * LN_2;
		if (!Double.isFinite(rawHashes) || rawHashes > 64) {
			throw new BloomUsageException("falsePositiveProbability requires more than 64 hash functions");
		}
		this.numHashFunctions = Math.max(1, (int) Math.round(rawHashes));
	}

	public long getExpectedInsertions() {
		return this.expectedInsertions;
	}

	public double getFalsePositiveProbability() {
		return this.falsePositiveProbability;
	}

	public long getNumBits() {
		return this.numBits;
	}

	public int getNumHashFunctions() {
		return this.numHashFunctions;
	}

	public String getHashAlgorithm() {
		return HASH_ALGORITHM;
	}

	public long getHashVersion() {
		return HASH_VERSION;
	}

	public long getGeneration() {
		return this.generation;
	}

}

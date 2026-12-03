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

/** Immutable requested Bloom filter parameters. */
public final class BloomFilterSettings {

	private final long expectedInsertions;

	private final double falsePositiveProbability;

	private final long generation;

	private BloomFilterSettings(long expectedInsertions, double falsePositiveProbability, long generation) {
		if (expectedInsertions <= 0) {
			throw new BloomUsageException("expectedInsertions must be positive");
		}
		if (!Double.isFinite(falsePositiveProbability) || falsePositiveProbability <= 0
				|| falsePositiveProbability >= 1) {
			throw new BloomUsageException("falsePositiveProbability must be between zero and one");
		}
		if (generation < 0) {
			throw new BloomUsageException("generation must not be negative");
		}
		this.expectedInsertions = expectedInsertions;
		this.falsePositiveProbability = falsePositiveProbability;
		this.generation = generation;
	}

	public static BloomFilterSettings of(long expectedInsertions, double falsePositiveProbability) {
		return new BloomFilterSettings(expectedInsertions, falsePositiveProbability, 0);
	}

	public static BloomFilterSettings of(long expectedInsertions, double falsePositiveProbability, long generation) {
		return new BloomFilterSettings(expectedInsertions, falsePositiveProbability, generation);
	}

	public long getExpectedInsertions() {
		return this.expectedInsertions;
	}

	public double getFalsePositiveProbability() {
		return this.falsePositiveProbability;
	}

	public long getGeneration() {
		return this.generation;
	}

}

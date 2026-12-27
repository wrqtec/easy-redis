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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BloomFilterMetadataTests {

	@Test
	void computesStandardBloomParameters() {
		BloomFilterMetadata metadata = new BloomFilterMetadata(BloomFilterSettings.of(1000, 0.01));
		assertThat(metadata.getNumBits()).isEqualTo(9586);
		assertThat(metadata.getNumHashFunctions()).isEqualTo(7);
		assertThat(metadata.getHashAlgorithm()).isEqualTo("SHA-256");
		assertThat(metadata.getHashVersion()).isEqualTo(1);
		assertThat(metadata.getGeneration()).isZero();
		BloomFilterMetadata stricter = new BloomFilterMetadata(BloomFilterSettings.of(1000, 0.001, 3));
		assertThat(stricter.getNumBits()).isEqualTo(14378);
		assertThat(stricter.getNumHashFunctions()).isEqualTo(10);
		assertThat(stricter.getGeneration()).isEqualTo(3);
	}

	@Test
	void invalidAndOverflowingParametersFailFast() {
		assertThatThrownBy(() -> BloomFilterSettings.of(0, 0.01)).isInstanceOf(BloomUsageException.class);
		assertThatThrownBy(() -> BloomFilterSettings.of(1, 0)).isInstanceOf(BloomUsageException.class);
		assertThatThrownBy(() -> BloomFilterSettings.of(1, 1)).isInstanceOf(BloomUsageException.class);
		assertThatThrownBy(() -> BloomFilterSettings.of(1, Double.NaN)).isInstanceOf(BloomUsageException.class);
		assertThatThrownBy(() -> BloomFilterSettings.of(1, 0.01, -1)).isInstanceOf(BloomUsageException.class);
		assertThatThrownBy(() -> new BloomFilterMetadata(BloomFilterSettings.of(1_000_000_000L, 0.01)))
			.isInstanceOf(BloomUsageException.class)
			.hasMessageContaining("bitmap bounds");
		assertThatThrownBy(() -> new BloomFilterMetadata(BloomFilterSettings.of(1, Double.MIN_NORMAL)))
			.isInstanceOf(BloomUsageException.class);
	}

	@Test
	void doubleHashOffsetsAreDeterministicAndWithinBitmap() {
		BloomFilterMetadata metadata = new BloomFilterMetadata(BloomFilterSettings.of(1000, 0.01));
		byte[] value = "member-42".getBytes(StandardCharsets.UTF_8);
		long[] first = BloomHashes.offsets(value, metadata);
		assertThat(BloomHashes.offsets(value, metadata)).containsExactly(first);
		assertThat(first).hasSize(7);
		assertThat(Arrays.stream(first).allMatch(offset -> offset >= 0 && offset < metadata.getNumBits())).isTrue();
		assertThat(Arrays.stream(BloomHashes.offsets(new byte[] { 0, -1, 127, 1 }, metadata))
			.allMatch(offset -> offset >= 0 && offset < metadata.getNumBits())).isTrue();
	}

	@Test
	void capacityResultUsesApproximateCounter() {
		assertThat(new BloomFilterAddResult(true, 10, 10).isCapacityExceeded()).isTrue();
		assertThat(new BloomFilterAddResult(false, 9, 10).isCapacityExceeded()).isFalse();
	}

}

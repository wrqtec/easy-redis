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

/** Result of one atomic Bloom add, including approximate capacity usage. */
public final class BloomFilterAddResult {

	private final boolean bitsChanged;

	private final long estimatedInsertions;

	private final long expectedInsertions;

	BloomFilterAddResult(boolean bitsChanged, long estimatedInsertions, long expectedInsertions) {
		this.bitsChanged = bitsChanged;
		this.estimatedInsertions = estimatedInsertions;
		this.expectedInsertions = expectedInsertions;
	}

	public boolean isBitsChanged() {
		return this.bitsChanged;
	}

	public long getEstimatedInsertions() {
		return this.estimatedInsertions;
	}

	public long getExpectedInsertions() {
		return this.expectedInsertions;
	}

	public boolean isCapacityExceeded() {
		return this.estimatedInsertions >= this.expectedInsertions;
	}

}

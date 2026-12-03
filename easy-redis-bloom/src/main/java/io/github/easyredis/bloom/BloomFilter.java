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

/** Persistent Redis bitmap Bloom filter. */
public interface BloomFilter extends AutoCloseable {

	BloomFilterAddResult add(String value);

	BloomFilterAddResult add(byte[] value);

	boolean mightContain(String value);

	boolean mightContain(byte[] value);

	long estimatedInsertions();

	BloomFilterMetadata getMetadata();

	/** Refresh and return the persisted active/rebuild state. */
	BloomFilterState getState();

	/** Clear all bits and the approximate counter while preserving immutable metadata. */
	void clear();

	String getInstanceName();

	@Override
	void close();

}

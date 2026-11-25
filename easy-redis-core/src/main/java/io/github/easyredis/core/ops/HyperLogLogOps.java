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

/**
 * HyperLogLog operations. Elements pass through the serializer.
 *
 * @author Easy Redis contributors
 */
public interface HyperLogLogOps {

	/**
	 * Add elements (PFADD).
	 * @param key the logical key
	 * @param elements the elements, non-empty
	 * @return {@code true} when the internal registers changed
	 */
	boolean add(String key, Object... elements);

	/**
	 * Estimate the cardinality of one or more HyperLogLogs (PFCOUNT). Multiple keys honor
	 * the cluster cross-slot policy.
	 * @param keys the logical keys, non-empty
	 * @return the estimated cardinality
	 */
	long count(String... keys);

	/**
	 * Merge HyperLogLogs into a destination (PFMERGE). All keys must be in the same slot;
	 * the cluster cross-slot policy applies.
	 * @param destination the destination logical key
	 * @param sourceKeys the source logical keys, non-empty
	 */
	void merge(String destination, String... sourceKeys);

}

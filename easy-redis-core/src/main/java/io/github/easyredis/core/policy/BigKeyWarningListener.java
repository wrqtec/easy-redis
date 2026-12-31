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
package io.github.easyredis.core.policy;

/**
 * SPI notified when the BigKey guard observes a threshold violation in
 * {@link BigKeyMode#WARN WARN} mode. Implementations must never throw and must never
 * block; they receive only masked keys and sizes — raw keys and values are never exposed.
 *
 * @author Easy Redis contributors
 */
public interface BigKeyWarningListener {

	/**
	 * A String value exceeded the byte threshold.
	 * @param instanceName the instance
	 * @param maskedKey the masked key, never the raw key
	 * @param sizeBytes the value size in bytes
	 * @param thresholdBytes the configured threshold
	 */
	default void onBigString(String instanceName, String maskedKey, long sizeBytes, long thresholdBytes) {
	}

	/**
	 * A collection exceeded the element-count or sampled-memory threshold.
	 * @param instanceName the instance
	 * @param maskedKey the masked key, never the raw key
	 * @param collectionType the collection kind (hash/list/set/zset)
	 * @param elementCount the observed element count
	 * @param threshold the configured element threshold
	 */
	default void onBigCollection(String instanceName, String maskedKey, String collectionType, long elementCount,
			long threshold) {
	}

}

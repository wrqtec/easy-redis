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
package io.github.easyredis.core.exception;

/**
 * Raised when a value exceeds the configured BigKey threshold while the policy is
 * {@code reject}. The message carries only the masked key and sizes — never raw key or
 * value content.
 *
 * @author Easy Redis contributors
 */
public class BigKeyRejectedException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param instanceName the affected instance
	 * @param maskedKey the masked key, never the raw key
	 * @param sizeBytes the offending value size in bytes
	 * @param thresholdBytes the configured threshold in bytes
	 */
	public BigKeyRejectedException(String instanceName, String maskedKey, long sizeBytes, long thresholdBytes) {
		super(EasyRedisErrorCode.BIG_KEY_REJECTED, instanceName, "value of " + sizeBytes + " bytes for key " + maskedKey
				+ " exceeds the BigKey threshold of " + thresholdBytes + " bytes", null);
	}

	/**
	 * Create the exception for a collection write that exceeds the element-count
	 * threshold.
	 * @param instanceName the affected instance
	 * @param maskedKey the masked key, never the raw key
	 * @param collectionType the collection kind (hash/list/set/zset)
	 * @param elementCount the offending element count
	 * @param threshold the configured element threshold
	 */
	public BigKeyRejectedException(String instanceName, String maskedKey, String collectionType, long elementCount,
			long threshold) {
		super(EasyRedisErrorCode.BIG_KEY_REJECTED, instanceName, collectionType + " write of " + elementCount
				+ " elements for key " + maskedKey + " exceeds the BigKey element threshold of " + threshold, null);
	}

}

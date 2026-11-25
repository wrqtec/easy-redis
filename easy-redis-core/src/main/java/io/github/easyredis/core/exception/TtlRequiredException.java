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
 * Raised when a write without TTL is attempted while the instance TTL policy is
 * {@code require-ttl: reject}. Rejecting is programmatically recognizable so callers can
 * adapt instead of mistaking the rejection for a Redis failure.
 *
 * @author Easy Redis contributors
 */
public class TtlRequiredException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param instanceName the affected instance
	 * @param maskedKey the masked key, never the raw key
	 */
	public TtlRequiredException(String instanceName, String maskedKey) {
		super(EasyRedisErrorCode.TTL_REQUIRED, instanceName,
				"write without TTL rejected by policy for key " + maskedKey, null);
	}

}

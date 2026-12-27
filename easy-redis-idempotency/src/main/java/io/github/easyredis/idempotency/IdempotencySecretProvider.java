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
package io.github.easyredis.idempotency;

/** Supplies an instance-scoped HMAC secret without storing it in annotation metadata. */
@FunctionalInterface
public interface IdempotencySecretProvider {

	/**
	 * Return at least 32 bytes of secret material for the instance.
	 * @param instanceName logical Easy Redis instance
	 * @return secret bytes; the caller defensively copies them
	 */
	byte[] secret(String instanceName);

}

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
package io.github.easyredis.core.resilience;

/**
 * Business SPI that supplies a fallback result when Redis is unavailable or its circuit
 * is open. Implementations select a result using the command, instance and optional
 * business key in {@link RedisFallbackContext}; typical results are a business default,
 * an empty domain value, or a value loaded from a local cache.
 *
 * <p>
 * There is deliberately no default implementation and no framework-provided {@code null}
 * fallback. A fallback result is an explicit business decision. Returning {@code null} is
 * permitted only when the application itself declares that this is the correct domain
 * value for the command. An implementation must not present an unknown or failed write as
 * successfully persisted.
 * </p>
 *
 * @author Easy Redis contributors
 */
@FunctionalInterface
public interface RedisFallbackHandler {

	/**
	 * Produce the application-declared fallback value.
	 * @param context command and failure context, never {@code null}
	 * @return the business fallback value, type-compatible with the command result
	 * @throws RuntimeException when no safe business fallback exists
	 */
	Object fallback(RedisFallbackContext context);

}

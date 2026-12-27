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

import java.lang.reflect.Method;

/** Converts invocation arguments to canonical bytes for request fingerprinting. */
@FunctionalInterface
public interface IdempotencyPayloadCanonicalizer {

	/**
	 * Canonicalize business arguments. The default Boot adapter returns an empty payload;
	 * applications can override it when arguments must participate in fingerprinting.
	 * @param method invoked business method
	 * @param arguments invocation arguments
	 * @return canonical, stable bytes
	 */
	byte[] canonicalize(Method method, Object[] arguments);

}

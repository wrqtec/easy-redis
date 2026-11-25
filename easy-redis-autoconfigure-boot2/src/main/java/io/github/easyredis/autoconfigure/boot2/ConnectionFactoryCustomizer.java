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
package io.github.easyredis.autoconfigure.boot2;

import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Collection SPI that customizes the connection factory of an instance right after
 * construction and before any connection is established. Implementations must not trigger
 * Redis connections. All beans of this type are collected, filtered by
 * {@link EasyRedisInstance} scope and applied in {@code @Order} order. Unqualified beans
 * apply to every instance.
 *
 * @author Easy Redis contributors
 */
@FunctionalInterface
public interface ConnectionFactoryCustomizer {

	/**
	 * Customize the connection factory of an instance.
	 * @param instanceName the logical instance name
	 * @param factory the connection factory, never {@code null}
	 */
	void customize(String instanceName, EasyRedisConnectionFactory factory);

}

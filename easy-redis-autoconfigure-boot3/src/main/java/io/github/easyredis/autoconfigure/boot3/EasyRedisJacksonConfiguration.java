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
package io.github.easyredis.autoconfigure.boot3;

import io.github.easyredis.serializer.jackson.JacksonEasyRedisSerializer;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * Registers the Jackson serializer as the built-in default when the optional
 * {@code easy-redis-serializer-jackson} module is on the classpath. Kept in a dedicated
 * auto-configuration so the optional Jackson classes are never loaded eagerly by the
 * shared auto-configuration. The bean participates in SPI resolution as the
 * lowest-precedence default: any user-declared {@code EasyRedisSerializer} bean (global
 * or {@link EasyRedisInstance}-scoped) wins over it for every instance.
 *
 * @author Easy Redis contributors
 */
@AutoConfiguration(after = EasyRedisAutoConfiguration.class)
@Conditional(SupportedSpringBootVersionCondition.class)
@ConditionalOnClass(JacksonEasyRedisSerializer.class)
public class EasyRedisJacksonConfiguration {

	/**
	 * Bean name of the built-in default serializer. The SPI resolver treats this bean as
	 * the built-in default (lowest precedence), so user beans — global or
	 * {@link EasyRedisInstance}-scoped — always win over it, and it never suppresses user
	 * beans through condition evaluation.
	 */
	static final String DEFAULT_SERIALIZER_BEAN_NAME = "easyRedisJacksonSerializer";

	/**
	 * The built-in default serializer.
	 * @return the Jackson serializer
	 */
	@Bean(DEFAULT_SERIALIZER_BEAN_NAME)
	JacksonEasyRedisSerializer easyRedisJacksonSerializer() {
		return JacksonEasyRedisSerializer.builder().build();
	}

}

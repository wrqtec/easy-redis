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
package io.github.easyredis.example.migration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Independently named legacy Spring Data Redis beans. Easy Redis does not reuse this
 * connection factory.
 *
 * @author Easy Redis contributors
 */
@Configuration(proxyBeanMethods = false)
class LegacyRedisConfiguration {

	@Bean
	LettuceConnectionFactory legacyRedisConnectionFactory(
			@Value("${example.migration.legacy.host:127.0.0.1}") String host,
			@Value("${example.migration.legacy.port:6379}") int port) {
		RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(host, port);
		return new LettuceConnectionFactory(configuration);
	}

	@Bean
	StringRedisTemplate legacyStringRedisTemplate(
			@Qualifier("legacyRedisConnectionFactory") LettuceConnectionFactory connectionFactory) {
		return new StringRedisTemplate(connectionFactory);
	}

}

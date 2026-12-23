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
package io.github.easyredis.autoconfigure.boot4;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.spec.SpecConverter;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.DefaultEasyRedisRefreshPort;
import io.github.easyredis.core.transport.SharedClientResources;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Environment;

/**
 * Auto-configuration for whitelisted runtime parameter refresh. Every attempt re-binds
 * the complete current {@link Environment}; no mutable configuration-properties snapshot
 * is reused. Runtime clients register themselves with the port when materialized.
 *
 * @author Easy Redis contributors
 */
@AutoConfiguration(after = EasyRedisAutoConfiguration.class)
@Conditional(SupportedSpringBootVersionCondition.class)
@ConditionalOnClass({ EasyRedisClient.class, io.lettuce.core.RedisClient.class })
@ConditionalOnProperty(name = { "easy.redis.enabled", "easy.redis.refresh.enabled" }, havingValue = "true",
		matchIfMissing = true)
@EnableConfigurationProperties({ EasyRedisProperties.class, EasyRedisRefreshProperties.class })
public class EasyRedisRefreshAutoConfiguration {

	/**
	 * Create the transactional refresh coordinator and publish every outcome through the
	 * Spring application-event mechanism.
	 * @param registryConfig the validated startup configuration
	 * @param resources the shared resource coordinator
	 * @param environment the live environment to re-bind
	 * @param eventPublisher the Spring event publisher
	 * @return the refresh coordinator
	 */
	@Bean(destroyMethod = "close")
	@ConditionalOnMissingBean
	DefaultEasyRedisRefreshPort easyRedisRefreshPort(EasyRedisRegistryConfig registryConfig,
			SharedClientResources resources, Environment environment, ApplicationEventPublisher eventPublisher) {
		return new DefaultEasyRedisRefreshPort(registryConfig, resources, eventPublisher::publishEvent, () -> {
			EasyRedisProperties properties = Binder.get(environment)
				.bind(EasyRedisClientRegistrar.BIND_PREFIX, EasyRedisProperties.class)
				.orElseGet(EasyRedisProperties::new);
			return SpecConverter.toRegistryConfig(properties);
		});
	}

	/**
	 * Expose explicit refresh and bridge Spring Cloud environment-change events without a
	 * compile-time Spring Cloud dependency.
	 * @param refreshPort the refresh coordinator
	 * @return the refresh trigger
	 */
	@Bean
	@ConditionalOnMissingBean
	EasyRedisRefreshTrigger easyRedisRefreshTrigger(DefaultEasyRedisRefreshPort refreshPort) {
		return new EasyRedisRefreshTrigger(refreshPort);
	}

}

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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.instance.InstanceRegistry;
import io.github.easyredis.core.ops.EasyRedisClient;

import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.env.Environment;

/**
 * Auto-configuration for easy-redis on Spring Boot 2. Binds the whole {@code easy.redis}
 * property tree into {@link EasyRedisProperties}, validates and converts it through the
 * core {@code SpecConverter} and declares one lazy {@code EasyRedisClient} bean per
 * configured instance via {@link EasyRedisClientRegistrar}. Assembly never connects to
 * Redis; connections are established on first use.
 *
 * <p>
 * Registered through {@code META-INF/spring.factories} under the
 * {@code org.springframework.boot.autoconfigure.EnableAutoConfiguration} key, the Spring
 * Boot 2 auto-configuration registration mechanism.
 *
 * @author Easy Redis contributors
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({ EasyRedisClient.class, io.lettuce.core.RedisClient.class })
@ConditionalOnProperty(name = "easy.redis.enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(EasyRedisProperties.class)
public class EasyRedisAutoConfiguration {

	private static final Log logger = LogFactory.getLog(EasyRedisAutoConfiguration.class);

	/**
	 * Registers the per-instance lazy client factory beans. Also publishes the validated
	 * {@link EasyRedisRegistryConfig} as an infrastructure bean. Binds from the
	 * environment directly because registry post-processors run before
	 * configuration-properties binding applies to beans.
	 * @param environment the environment
	 * @return the registrar
	 */
	@Bean
	static EasyRedisClientRegistrar easyRedisClientRegistrar(Environment environment) {
		return new EasyRedisClientRegistrar(environment);
	}

	/**
	 * The core instance registry, exposed for health and lifecycle integration.
	 * @param registryConfig the registry configuration
	 * @return the instance registry
	 */
	@Bean
	InstanceRegistry easyRedisInstanceRegistry(EasyRedisRegistryConfig registryConfig) {
		return InstanceRegistry.of(registryConfig);
	}

	/**
	 * Warns once at startup when Spring Data Redis is on the classpath alongside
	 * easy-redis, unless {@code easy.redis.legacy-warn=false}.
	 * @param properties the bound properties
	 * @return the listener
	 */
	@Bean
	@ConditionalOnClass(name = "org.springframework.data.redis.core.RedisOperations")
	ApplicationListener<ContextRefreshedEvent> easyRedisLegacyCoexistenceWarner(EasyRedisProperties properties) {
		return event -> {
			if (!Boolean.FALSE.equals(properties.getLegacyWarn())) {
				logger.warn("Both easy-redis and Spring Data Redis are on the classpath. They are independent: "
						+ "easy-redis manages its own EasyRedisClient beans and does not reuse RedisConnectionFactory. "
						+ "Set easy.redis.legacy-warn=false to silence this warning.");
			}
		};
	}

	/**
	 * Prints the INFO startup summary, one line per instance with credentials masked.
	 * @param registryConfig the registry configuration
	 * @return the listener
	 */
	@Bean
	ApplicationListener<ContextRefreshedEvent> easyRedisStartupSummaryLogger(EasyRedisRegistryConfig registryConfig) {
		return event -> StartupSummary.log(registryConfig);
	}

	/**
	 * Bridges container shutdown into the ER-133 graceful shutdown of every materialized
	 * client. Its phase sits below the web graceful-shutdown phase, so web ingress drains
	 * before Redis clients stop accepting commands.
	 * @param registryConfig the registry configuration
	 * @return the client lifecycle
	 */
	@Bean
	EasyRedisClientLifecycle easyRedisClientLifecycle(EasyRedisRegistryConfig registryConfig) {
		return new EasyRedisClientLifecycle(registryConfig);
	}

	/**
	 * Registers the {@code @RedisListener} infrastructure. Static and dependency-free so
	 * the bean post-processor applies to all beans without early-instantiation side
	 * effects; instance clients are materialized lazily only when at least one listener
	 * exists. The processor's lifecycle phase sits between web graceful shutdown and
	 * {@link EasyRedisClientLifecycle}, so listeners stop receiving messages before the
	 * connections close. {@code easy.redis.enabled=false} backs off the whole
	 * configuration, listeners included.
	 * @return the listener annotation bean post-processor
	 */
	@Bean
	static RedisListenerAnnotationBeanPostProcessor easyRedisListenerAnnotationBeanPostProcessor() {
		return new RedisListenerAnnotationBeanPostProcessor();
	}

	/**
	 * Registers the critical-aware {@code easyRedis} readiness indicator only when Spring
	 * Boot Actuator is on the classpath; without Actuator nothing is assembled.
	 */
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(HealthIndicator.class)
	static class EasyRedisHealthIndicatorConfiguration {

		@Bean
		@ConditionalOnMissingBean(name = "easyRedisHealthIndicator")
		EasyRedisHealthIndicator easyRedisHealthIndicator(EasyRedisRegistryConfig registryConfig,
				ListableBeanFactory beanFactory) {
			return new EasyRedisHealthIndicator(registryConfig, beanFactory);
		}

	}

}

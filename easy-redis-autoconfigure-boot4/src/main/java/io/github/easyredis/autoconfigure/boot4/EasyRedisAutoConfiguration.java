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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.instance.InstanceRegistry;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.DefaultEasyRedisRefreshPort;
import io.github.easyredis.core.resilience.RedisCommandExecutor;
import io.github.easyredis.core.resilience.RedisFallbackHandler;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.resilience4j.Resilience4jRedisCommandExecutor;
import io.github.easyredis.core.transport.SharedClientResources;

import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Role;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.env.Environment;

/**
 * Auto-configuration for easy-redis on Spring Boot 4. Binds the whole {@code easy.redis}
 * property tree into {@link EasyRedisProperties}, validates and converts it through the
 * core {@code SpecConverter} and declares one lazy {@code EasyRedisClient} bean per
 * configured instance via {@link EasyRedisClientRegistrar}. Assembly never connects to
 * Redis; connections are established on first use.
 *
 * @author Easy Redis contributors
 */
@AutoConfiguration
@Conditional(SupportedSpringBootVersionCondition.class)
@Import(EasyRedisClientRegistrar.class)
@ConditionalOnClass({ EasyRedisClient.class, io.lettuce.core.RedisClient.class })
@ConditionalOnProperty(name = "easy.redis.enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(EasyRedisProperties.class)
public class EasyRedisAutoConfiguration {

	private static final Log logger = LogFactory.getLog(EasyRedisAutoConfiguration.class);

	/**
	 * Publishes the single validated configuration snapshot used by client registration,
	 * refresh and the remaining infrastructure. A static bean method avoids early
	 * instantiation of the auto-configuration class and is supported by Spring AOT
	 * without an instance supplier.
	 * @param environment the environment
	 * @return the validated registry configuration
	 */
	@Bean
	@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
	static EasyRedisRegistryConfig easyRedisRegistryConfig(Environment environment) {
		return EasyRedisClientRegistrar.bindRegistryConfig(environment);
	}

	/**
	 * The core instance registry, exposed for health and lifecycle integration.
	 * @param registryConfig the registry configuration
	 * @param refreshPort the optional refresh coordinator
	 * @return the instance registry
	 */
	@Bean
	InstanceRegistry easyRedisInstanceRegistry(EasyRedisRegistryConfig registryConfig,
			ObjectProvider<DefaultEasyRedisRefreshPort> refreshPort) {
		DefaultEasyRedisRefreshPort coordinator = refreshPort.getIfAvailable();
		return (coordinator != null) ? coordinator.getInstanceRegistry() : InstanceRegistry.of(registryConfig);
	}

	/**
	 * One process-wide shared-resource coordinator. An explicitly supplied core resources
	 * holder is externally managed and is never shut down by easy-redis.
	 */
	@Bean(destroyMethod = "close")
	@ConditionalOnMissingBean
	SharedClientResources easyRedisSharedClientResources(EasyRedisRegistryConfig registryConfig,
			ObjectProvider<EasyRedisClientResources> externalResources) {
		EasyRedisClientResources external = externalResources.getIfAvailable();
		if (external != null) {
			return SharedClientResources.of(external, registryConfig.getClientResources(),
					EasyRedisClientResources::owned);
		}
		return SharedClientResources.owned(registryConfig.getClientResources());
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

	/**
	 * Assembles the {@code @EasyLock} AOP support only when the lock module and Spring
	 * AOP are on the classpath and {@code easy.redis.lock.enabled} is not {@code false}
	 * (design section 11.1). The advisor runs at {@code easy.redis.lock.aspect-order}
	 * (default {@code -300}, outside idempotency/cache/user-transaction advisors per the
	 * unified annotation contract of design section 11). The registrar guarantees an
	 * auto-proxy creator exists even in applications without other AOP infrastructure, so
	 * {@code @EasyLock} never silently stops working.
	 */
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(name = { "io.github.easyredis.lock.EasyRedisLock",
			"org.springframework.aop.framework.autoproxy.AbstractAutoProxyCreator" })
	@ConditionalOnProperty(name = "easy.redis.lock.enabled", havingValue = "true", matchIfMissing = true)
	@EnableConfigurationProperties(EasyRedisLockProperties.class)
	static class EasyRedisLockAspectConfiguration {

		/**
		 * Guarantees the presence of an auto-proxy creator; a no-op when the application
		 * already registered one.
		 * @return the registrar
		 */
		@Bean
		static EasyLockAutoProxyRegistrar easyLockAutoProxyRegistrar() {
			return new EasyLockAutoProxyRegistrar();
		}

		/**
		 * The method interceptor performing acquire/proceed/release.
		 * @return the interceptor
		 */
		@Bean
		EasyLockInterceptor easyLockInterceptor() {
			return new EasyLockInterceptor();
		}

		/**
		 * The advisor binding the interceptor to {@code @EasyLock} methods. Marked as
		 * infrastructure so the {@code InfrastructureAdvisorAutoProxyCreator} registered
		 * by {@link EasyLockAutoProxyRegistrar} applies it without any AspectJ weaver.
		 * @param interceptor the interceptor
		 * @param properties the lock aspect properties
		 * @return the advisor
		 */
		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		EasyLockAdvisor easyLockAdvisor(EasyLockInterceptor interceptor, EasyRedisLockProperties properties) {
			return new EasyLockAdvisor(interceptor, properties.getAspectOrder());
		}

	}

	/**
	 * Assembles the rate-limit advisor at -400, outside the lock advisor by design
	 * section 11.
	 */
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(name = { "io.github.easyredis.ratelimit.EasyRedisRateLimiter",
			"org.springframework.aop.framework.autoproxy.AbstractAutoProxyCreator" })
	@ConditionalOnProperty(name = "easy.redis.ratelimit.enabled", havingValue = "true", matchIfMissing = true)
	@EnableConfigurationProperties(EasyRedisRateLimitProperties.class)
	static class EasyRedisRateLimitAspectConfiguration {

		@Bean
		static RateLimiterAutoProxyRegistrar rateLimiterAutoProxyRegistrar() {
			return new RateLimiterAutoProxyRegistrar();
		}

		@Bean
		RateLimiterInterceptor rateLimiterInterceptor() {
			return new RateLimiterInterceptor();
		}

		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		RateLimiterAdvisor rateLimiterAdvisor(RateLimiterInterceptor interceptor,
				EasyRedisRateLimitProperties properties) {
			return new RateLimiterAdvisor(interceptor, properties.getAspectOrder());
		}

	}

	/**
	 * Assembles @Idempotent inside rate-limit/lock and outside the user transaction
	 * advisor. HMAC secrets and payload canonicalization are explicit SPI beans.
	 */
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(name = { "io.github.easyredis.idempotency.IdempotencyStore",
			"org.springframework.aop.framework.autoproxy.AbstractAutoProxyCreator",
			"org.springframework.transaction.PlatformTransactionManager" })
	@ConditionalOnProperty(name = "easy.redis.idempotency.enabled", havingValue = "true", matchIfMissing = true)
	@EnableConfigurationProperties(EasyRedisIdempotencyProperties.class)
	static class EasyRedisIdempotencyAspectConfiguration {

		@Bean
		static IdempotentAutoProxyRegistrar idempotentAutoProxyRegistrar() {
			return new IdempotentAutoProxyRegistrar();
		}

		@Bean
		IdempotentInterceptor idempotentInterceptor(EasyRedisRegistryConfig registryConfig,
				EasyRedisIdempotencyProperties properties) {
			return new IdempotentInterceptor(registryConfig, properties);
		}

		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		IdempotentAdvisor idempotentAdvisor(IdempotentInterceptor interceptor,
				EasyRedisIdempotencyProperties properties) {
			return new IdempotentAdvisor(interceptor, properties.getAspectOrder());
		}

	}

	/** Assembles the cache advisor outside rate limiting, locking and idempotency. */
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(name = { "io.github.easyredis.cache.MultiLevelCache",
			"org.springframework.aop.framework.autoproxy.AbstractAutoProxyCreator" })
	@ConditionalOnProperty(name = "easy.redis.cache.enabled", havingValue = "true", matchIfMissing = true)
	@EnableConfigurationProperties(EasyRedisCacheProperties.class)
	static class EasyRedisCacheAspectConfiguration {

		@Bean
		static EasyCacheableAutoProxyRegistrar easyCacheableAutoProxyRegistrar() {
			return new EasyCacheableAutoProxyRegistrar();
		}

		@Bean
		EasyCacheableInterceptor easyCacheableInterceptor(EasyRedisRegistryConfig registryConfig,
				EasyRedisCacheProperties properties) {
			return new EasyCacheableInterceptor(registryConfig, properties);
		}

		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		EasyCacheableAdvisor easyCacheableAdvisor(EasyCacheableInterceptor interceptor,
				EasyRedisCacheProperties properties) {
			return new EasyCacheableAdvisor(interceptor, properties.getAspectOrder());
		}

	}

	/**
	 * Opt-in Resilience4j command decoration. No bean is created when Resilience4j is
	 * absent, and a user-supplied {@link RedisCommandExecutor} takes precedence.
	 */
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass({ CircuitBreaker.class, Resilience4jRedisCommandExecutor.class })
	@ConditionalOnProperty(name = "easy.redis.resilience4j.enabled", havingValue = "true")
	@EnableConfigurationProperties(EasyRedisResilience4jProperties.class)
	static class EasyRedisResilience4jConfiguration {

		@Bean
		@ConditionalOnMissingBean(RedisCommandExecutor.class)
		Resilience4jRedisCommandExecutor easyRedisResilience4jCommandExecutor(
				EasyRedisResilience4jProperties properties, ObjectProvider<RedisFallbackHandler> fallbackHandler) {
			CircuitBreakerConfig config = CircuitBreakerConfig.custom()
				.slidingWindowType(properties.getSlidingWindowType())
				.slidingWindowSize(properties.getSlidingWindowSize())
				.minimumNumberOfCalls(properties.getMinimumNumberOfCalls())
				.failureRateThreshold(properties.getFailureRateThreshold())
				.waitDurationInOpenState(properties.getWaitDurationInOpenState())
				.permittedNumberOfCallsInHalfOpenState(properties.getPermittedNumberOfCallsInHalfOpenState())
				.automaticTransitionFromOpenToHalfOpenEnabled(
						properties.isAutomaticTransitionFromOpenToHalfOpenEnabled())
				.build();
			return new Resilience4jRedisCommandExecutor(CircuitBreakerRegistry.of(config),
					properties.getFailurePolicy(), fallbackHandler.getIfAvailable());
		}

	}

}

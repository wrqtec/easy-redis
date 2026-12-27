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

import java.util.Arrays;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.ratelimit.RateLimitAlgorithm;
import io.github.easyredis.ratelimit.RateLimitEventListener;
import io.github.easyredis.ratelimit.RateLimitExceededException;
import io.github.easyredis.ratelimit.RateLimitFailurePolicy;
import io.github.easyredis.ratelimit.RateLimitRejectContext;
import io.github.easyredis.ratelimit.RateLimitRejectHandler;
import io.github.easyredis.ratelimit.RateLimitSettings;
import io.github.easyredis.ratelimit.RateLimitTestSupport.Server;
import io.github.easyredis.ratelimit.RateLimiter;
import org.junit.jupiter.api.Test;

import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ER-211 real Spring proxy contract at the deterministic Redis script boundary.
 */
class RateLimiterAspectTests {

	@Test
	void definitiveRejectionUsesDefaultHandlerAndNeverEntersBusiness() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			assertThat(service.limited()).isEqualTo("ok");
			assertThat(service.limited()).isEqualTo("ok");
			assertThat(context.getBean("defaultRateServer", Server.class).tokenBalances()).containsExactly(0L);
			assertThatThrownBy(service::limited).isInstanceOf(RateLimitExceededException.class);
			assertThat(target(service).limitedInvocations).isEqualTo(2);
		}
	}

	@Test
	void spelNamedInstanceAndUnknownInstanceFollowUnifiedContract() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			Server defaults = context.getBean("defaultRateServer", Server.class);
			Server orders = context.getBean("ordersRateServer", Server.class);
			service.byName("A-42");
			service.named();
			assertThatThrownBy(service::unknown).isInstanceOf(EasyRedisConfigurationException.class)
				.hasMessageContaining("ER-CFG-009");
			assertThat(target(service).unknownInvocations).isZero();
			assertThat(defaults.metrics().rejected()).isZero();
			assertThat(orders.metrics().rejected()).isZero();
		}
	}

	@Test
	void failOpenIsExplicitlyCountedAndFailClosedPropagates() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			Server server = context.getBean("defaultRateServer", Server.class);
			server.failNext();
			assertThat(service.failOpen()).isEqualTo("open");
			assertThat(server.metrics().failOpen()).isEqualTo(1);
			assertThat(server.metrics().failures()).isEqualTo(1);
			server.failNext();
			assertThatThrownBy(service::failClosed).hasMessageContaining("simulated Redis failure");
			assertThat(target(service).closedInvocations).isZero();
		}
	}

	@Test
	void customRejectHandlerReplacesInvocation() {
		try (AnnotationConfigApplicationContext context = openContext(HandlerConfiguration.class)) {
			BusinessService service = context.getBean(BusinessService.class);
			assertThat(service.handled()).isEqualTo("business");
			assertThat(service.handled()).isEqualTo("degraded:handled");
			assertThat(target(service).handledInvocations).isEqualTo(1);
		}
	}

	@Test
	void slidingWindowBudgetIsAlwaysFailClosedEvenUnderFailOpen() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			assertThatThrownBy(service::windowBudget).hasMessageContaining("ER-RATE-005");
			assertThat(target(service).windowInvocations).isZero();
		}
	}

	@Test
	void selfInvocationBypassesProxyAsDocumented() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			service.selfInvoke();
			service.selfInvoke();
			assertThat(target(service).selfInvocations).isEqualTo(2);
		}
	}

	@Test
	void defaultOrderIsOutsideLockAndContextCloseClosesManagerScope() {
		AnnotationConfigApplicationContext context = openContext();
		Server server = context.getBean("defaultRateServer", Server.class);
		assertThat(context.getBean(RateLimiterAdvisor.class).getOrder()).isEqualTo(-400);
		assertThat(context.getBean(RateLimiterAdvisor.class).getOrder())
			.isLessThan(new EasyLockAdvisor(new EasyLockInterceptor(), -300).getOrder());
		assertThat(new EasyRedisRateLimitProperties().isEnabled()).isTrue();
		context.getBean(BusinessService.class).limited();
		context.close();
		assertThat(server.scopeClosed()).isTrue();
	}

	@SuppressWarnings("unchecked")
	private static <T> T target(T proxy) {
		try {
			return (T) ((Advised) proxy).getTargetSource().getTarget();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static AnnotationConfigApplicationContext openContext(Class<?>... additional) {
		AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
		context.register(AspectConfiguration.class);
		if (additional.length > 0) {
			context.register(additional);
		}
		new RateLimiterAutoProxyRegistrar().postProcessBeanDefinitionRegistry(context);
		context.refresh();
		return context;
	}

	@Configuration(proxyBeanMethods = false)
	static class AspectConfiguration {

		@Bean
		RateLimiterInterceptor rateLimiterInterceptor() {
			return new RateLimiterInterceptor();
		}

		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		RateLimiterAdvisor rateLimiterAdvisor(RateLimiterInterceptor interceptor) {
			return new RateLimiterAdvisor(interceptor, -400);
		}

		@Bean
		EasyRedisRegistryConfig easyRedisRegistryConfig() {
			RedisNodeAddress node = RedisNodeAddress.of("127.0.0.1", 6379);
			return EasyRedisRegistryConfig.of(Arrays.asList(
					EasyRedisInstanceConfig.builder("default", RedisMode.STANDALONE).nodes(Arrays.asList(node)).build(),
					EasyRedisInstanceConfig.builder("orders", RedisMode.STANDALONE).nodes(Arrays.asList(node)).build()),
					null);
		}

		@Bean
		Server defaultRateServer() {
			return new Server();
		}

		@Bean
		Server ordersRateServer() {
			return new Server();
		}

		@Bean(name = "easyRedisClient")
		EasyRedisClient defaultRedisClient(@Qualifier("defaultRateServer") Server server) {
			return server.client();
		}

		@Bean(name = "ordersRedisClient")
		EasyRedisClient ordersRedisClient(@Qualifier("ordersRateServer") Server server) {
			return server.client();
		}

		@Bean
		RateLimitSettings rateLimitSettings() {
			return RateLimitSettings.builder().maxWindowEntries(2).build();
		}

		@Bean
		RateLimitEventListener rateLimitEventListener() {
			return RateLimitEventListener.noop();
		}

		@Bean
		BusinessService businessService() {
			return new BusinessService();
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class HandlerConfiguration {

		@Bean
		RateLimitRejectHandler rateLimitRejectHandler() {
			return new RateLimitRejectHandler() {
				@Override
				public Object handle(RateLimitRejectContext context) {
					return "degraded:" + context.getKey();
				}
			};
		}

	}

	static class BusinessService {

		int limitedInvocations;

		int unknownInvocations;

		int closedInvocations;

		int handledInvocations;

		int windowInvocations;

		int selfInvocations;

		@RateLimiter(key = "'limited'", capacity = 2)
		public String limited() {
			this.limitedInvocations++;
			return "ok";
		}

		@RateLimiter(key = "'user:' + #id", capacity = 2)
		public void byName(String id) {
		}

		@RateLimiter(key = "'named'", instance = "orders", capacity = 2)
		public void named() {
		}

		@RateLimiter(key = "'unknown'", instance = "missing", capacity = 2)
		public void unknown() {
			this.unknownInvocations++;
		}

		@RateLimiter(key = "'open'", capacity = 1, failurePolicy = RateLimitFailurePolicy.FAIL_OPEN)
		public String failOpen() {
			return "open";
		}

		@RateLimiter(key = "'closed'", capacity = 1)
		public void failClosed() {
			this.closedInvocations++;
		}

		@RateLimiter(key = "'handled'", capacity = 1)
		public String handled() {
			this.handledInvocations++;
			return "business";
		}

		@RateLimiter(key = "'window'", capacity = 3, cost = 3, algorithm = RateLimitAlgorithm.SLIDING_WINDOW_LOG,
				failurePolicy = RateLimitFailurePolicy.FAIL_OPEN)
		public void windowBudget() {
			this.windowInvocations++;
		}

		public void selfInvoke() {
			selfLimited();
		}

		@RateLimiter(key = "'self'", capacity = 1)
		public void selfLimited() {
			this.selfInvocations++;
		}

	}

}

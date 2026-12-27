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

import java.time.Duration;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.resilience.RedisCommandContext;
import io.github.easyredis.core.resilience.RedisCommandExecutor;
import io.github.easyredis.core.resilience.RedisFailurePolicy;
import io.github.easyredis.core.resilience.RedisFallbackHandler;
import io.github.easyredis.resilience4j.Resilience4jRedisCommandExecutor;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Optional Resilience4j assembly and property contract on Boot 3.
 *
 * @author Easy Redis contributors
 */
class EasyRedisResilience4jAutoConfigurationTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(EasyRedisAutoConfiguration.class))
		.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399");

	@Test
	void integrationIsDisabledByDefault() {
		this.runner.run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(RedisCommandExecutor.class);
			assertThat(context).doesNotHaveBean(EasyRedisResilience4jProperties.class);
		});
	}

	@Test
	void failOpenBindsRulesAndReturnsOnlyTheBusinessDeclaredValue() {
		this.runner.withUserConfiguration(FallbackConfiguration.class)
			.withPropertyValues("easy.redis.resilience4j.enabled=true",
					"easy.redis.resilience4j.failure-policy=fail-open",
					"easy.redis.resilience4j.sliding-window-type=count-based",
					"easy.redis.resilience4j.sliding-window-size=7",
					"easy.redis.resilience4j.minimum-number-of-calls=3",
					"easy.redis.resilience4j.failure-rate-threshold=25.5",
					"easy.redis.resilience4j.wait-duration-in-open-state=2s",
					"easy.redis.resilience4j.permitted-number-of-calls-in-half-open-state=4",
					"easy.redis.resilience4j.automatic-transition-from-open-to-half-open-enabled=true")
			.run(context -> {
				assertThat(context).hasSingleBean(Resilience4jRedisCommandExecutor.class);
				EasyRedisResilience4jProperties properties = context.getBean(EasyRedisResilience4jProperties.class);
				assertThat(properties.getFailurePolicy()).isEqualTo(RedisFailurePolicy.FAIL_OPEN);
				assertThat(properties.getSlidingWindowType()).isEqualTo(SlidingWindowType.COUNT_BASED);
				assertThat(properties.getSlidingWindowSize()).isEqualTo(7);
				assertThat(properties.getMinimumNumberOfCalls()).isEqualTo(3);
				assertThat(properties.getFailureRateThreshold()).isEqualTo(25.5f);
				assertThat(properties.getWaitDurationInOpenState()).isEqualTo(Duration.ofSeconds(2));
				assertThat(properties.getPermittedNumberOfCallsInHalfOpenState()).isEqualTo(4);
				assertThat(properties.isAutomaticTransitionFromOpenToHalfOpenEnabled()).isTrue();

				RedisCommandExecutor executor = context.getBean(RedisCommandExecutor.class);
				String result = executor.execute(RedisCommandContext.of("orders", "string.get", "customer-42"), () -> {
					throw new IllegalStateException("unavailable");
				});
				assertThat(result).isEqualTo("business-default:customer-42");
			});
	}

	@Test
	void failClosedIsDefaultAndPropagatesFailureWithoutFallback() {
		this.runner.withPropertyValues("easy.redis.resilience4j.enabled=true").run(context -> {
			assertThat(context.getBean(EasyRedisResilience4jProperties.class).getFailurePolicy())
				.isEqualTo(RedisFailurePolicy.FAIL_CLOSED);
			RedisCommandExecutor executor = context.getBean(RedisCommandExecutor.class);
			IllegalStateException failure = new IllegalStateException("unavailable");
			assertThatThrownBy(() -> executor.execute(RedisCommandContext.of("orders", "string.get"), () -> {
				throw failure;
			})).isSameAs(failure);
		});
	}

	@Test
	void missingResilience4jLeavesCommandPathUndecoratedEvenWhenRequested() {
		this.runner.withClassLoader(new FilteredClassLoader(CircuitBreaker.class))
			.withPropertyValues("easy.redis.resilience4j.enabled=true")
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context).doesNotHaveBean(RedisCommandExecutor.class);
				assertThat(context).doesNotHaveBean(EasyRedisResilience4jProperties.class);
			});
	}

	@Configuration(proxyBeanMethods = false)
	static class FallbackConfiguration {

		@Bean
		RedisFallbackHandler redisFallbackHandler() {
			return context -> "business-default:" + context.getBusinessKey();
		}

	}

}

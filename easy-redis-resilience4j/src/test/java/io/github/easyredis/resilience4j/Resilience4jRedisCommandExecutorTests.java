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
package io.github.easyredis.resilience4j;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.RedisFallbackRequiredException;
import io.github.easyredis.core.resilience.RedisCommandContext;
import io.github.easyredis.core.resilience.RedisFailurePolicy;
import io.github.easyredis.core.resilience.RedisFallbackReason;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Circuit-breaker and explicit fallback contract tests. Commands are suppliers under
 * test, not an embedded or mocked Redis replacement.
 *
 * @author Easy Redis contributors
 */
class Resilience4jRedisCommandExecutorTests {

	@Test
	void failOpenUsesBusinessValueSelectedByCommandAndBusinessKey() {
		AtomicReference<RedisFallbackReason> reason = new AtomicReference<>();
		Resilience4jRedisCommandExecutor executor = executor(RedisFailurePolicy.FAIL_OPEN, context -> {
			assertThat(context.getInstanceName()).isEqualTo("orders");
			assertThat(context.getOperation()).isEqualTo("string.get");
			assertThat(context.getBusinessKey()).isEqualTo("customer-42");
			assertThat(context.getCause()).hasMessage("unavailable");
			reason.set(context.getReason());
			return "local-cache-value";
		});
		RedisCommandContext command = RedisCommandContext.of("orders", "string.get", "customer-42");

		String result = executor.execute(command, () -> {
			throw new IllegalStateException("unavailable");
		});

		assertThat(result).isEqualTo("local-cache-value");
		assertThat(reason.get()).isEqualTo(RedisFallbackReason.REDIS_FAILURE);
	}

	@Test
	void failClosedPropagatesOriginalFailureWithoutInvokingFallback() {
		AtomicBoolean invoked = new AtomicBoolean();
		Resilience4jRedisCommandExecutor executor = executor(RedisFailurePolicy.FAIL_CLOSED, context -> {
			invoked.set(true);
			return "must-not-be-used";
		});
		IllegalStateException failure = new IllegalStateException("unavailable");

		assertThatThrownBy(() -> executor.execute(RedisCommandContext.of("orders", "string.get"), () -> {
			throw failure;
		})).isSameAs(failure);
		assertThat(invoked).isFalse();
	}

	@Test
	void failOpenWithoutBusinessHandlerFailsInsteadOfReturningNull() {
		Resilience4jRedisCommandExecutor executor = executor(RedisFailurePolicy.FAIL_OPEN, null);
		IllegalStateException failure = new IllegalStateException("unavailable");

		assertThatThrownBy(() -> executor.execute(RedisCommandContext.of("orders", "string.get"), () -> {
			throw failure;
		})).isInstanceOf(RedisFallbackRequiredException.class).hasMessageContaining("ER-CMD-016").hasCause(failure);
	}

	@Test
	void openCircuitFallsBackWithoutCallingRedisThenHalfOpenSuccessClosesIt() {
		CircuitBreakerRegistry registry = registry(2, 1);
		AtomicInteger redisCalls = new AtomicInteger();
		AtomicReference<RedisFallbackReason> lastReason = new AtomicReference<>();
		Resilience4jRedisCommandExecutor executor = new Resilience4jRedisCommandExecutor(registry,
				RedisFailurePolicy.FAIL_OPEN, context -> {
					lastReason.set(context.getReason());
					return "business-default";
				});
		RedisCommandContext context = RedisCommandContext.of("orders", "string.get");
		AtomicBoolean healthy = new AtomicBoolean();

		for (int i = 0; i < 2; i++) {
			assertThat(executor.<String>execute(context, () -> {
				redisCalls.incrementAndGet();
				if (!healthy.get()) {
					throw new IllegalStateException("unavailable");
				}
				return "redis-value";
			})).isEqualTo("business-default");
		}
		CircuitBreaker circuitBreaker = registry.circuitBreaker("orders");
		assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

		assertThat(executor.<String>execute(context, () -> {
			redisCalls.incrementAndGet();
			return "must-not-run";
		})).isEqualTo("business-default");
		assertThat(redisCalls).hasValue(2);
		assertThat(lastReason.get()).isEqualTo(RedisFallbackReason.CIRCUIT_OPEN);

		circuitBreaker.transitionToHalfOpenState();
		healthy.set(true);
		assertThat(executor.<String>execute(context, () -> {
			redisCalls.incrementAndGet();
			return "redis-value";
		})).isEqualTo("redis-value");
		assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
		assertThat(executor.execute(context, () -> "after-recovery")).isEqualTo("after-recovery");
	}

	@Test
	void halfOpenFailureReopensCircuitAndLaterPermittedSuccessRecovers() {
		CircuitBreakerRegistry registry = registry(1, 1);
		Resilience4jRedisCommandExecutor executor = new Resilience4jRedisCommandExecutor(registry,
				RedisFailurePolicy.FAIL_CLOSED, null);
		RedisCommandContext context = RedisCommandContext.of("orders", "string.get");
		CircuitBreaker circuitBreaker = registry.circuitBreaker("orders");

		assertThatThrownBy(() -> executor.execute(context, () -> {
			throw new IllegalStateException("first outage");
		})).hasMessage("first outage");
		assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
		circuitBreaker.transitionToHalfOpenState();
		assertThatThrownBy(() -> executor.execute(context, () -> {
			throw new IllegalStateException("still unavailable");
		})).hasMessage("still unavailable");
		assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

		circuitBreaker.transitionToHalfOpenState();
		assertThat(executor.execute(context, () -> "recovered")).isEqualTo("recovered");
		assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

	@Test
	void asyncFailureAndCircuitRejectionBothUseExplicitFallback() {
		CircuitBreakerRegistry registry = registry(1, 1);
		Resilience4jRedisCommandExecutor executor = new Resilience4jRedisCommandExecutor(registry,
				RedisFailurePolicy.FAIL_OPEN, context -> "async-" + context.getReason().name());
		RedisCommandContext context = RedisCommandContext.of("orders", "string.get");
		CompletableFuture<String> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("unavailable"));

		assertThat(executor.executeAsync(context, () -> failed).join()).isEqualTo("async-REDIS_FAILURE");
		assertThat(executor.executeAsync(context, () -> CompletableFuture.completedFuture("must-not-run")).join())
			.isEqualTo("async-CIRCUIT_OPEN");
	}

	@Test
	void asyncHalfOpenSuccessRestoresDirectResults() {
		CircuitBreakerRegistry registry = registry(1, 1);
		Resilience4jRedisCommandExecutor executor = new Resilience4jRedisCommandExecutor(registry,
				RedisFailurePolicy.FAIL_OPEN, context -> "fallback");
		RedisCommandContext context = RedisCommandContext.of("orders", "string.get");
		CompletableFuture<String> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("unavailable"));
		assertThat(executor.executeAsync(context, () -> failed).join()).isEqualTo("fallback");

		CircuitBreaker circuitBreaker = registry.circuitBreaker("orders");
		circuitBreaker.transitionToHalfOpenState();
		assertThat(executor.executeAsync(context, () -> CompletableFuture.completedFuture("recovered")).join())
			.isEqualTo("recovered");
		assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

	@Test
	void failClosedAsyncPreservesOriginalCompletionFailure() {
		Resilience4jRedisCommandExecutor executor = executor(RedisFailurePolicy.FAIL_CLOSED, null);
		CompletableFuture<String> failed = new CompletableFuture<>();
		IllegalStateException failure = new IllegalStateException("unavailable");
		failed.completeExceptionally(failure);

		assertThatThrownBy(
				() -> executor.executeAsync(RedisCommandContext.of("orders", "string.get"), () -> failed).join())
			.isInstanceOf(CompletionException.class)
			.hasCause(failure);
	}

	private static Resilience4jRedisCommandExecutor executor(RedisFailurePolicy policy,
			io.github.easyredis.core.resilience.RedisFallbackHandler fallbackHandler) {
		return new Resilience4jRedisCommandExecutor(registry(2, 2), policy, fallbackHandler);
	}

	private static CircuitBreakerRegistry registry(int windowSize, int halfOpenCalls) {
		CircuitBreakerConfig config = CircuitBreakerConfig.custom()
			.slidingWindowSize(windowSize)
			.minimumNumberOfCalls(windowSize)
			.failureRateThreshold(100.0f)
			.permittedNumberOfCallsInHalfOpenState(halfOpenCalls)
			.build();
		return CircuitBreakerRegistry.of(config);
	}

}

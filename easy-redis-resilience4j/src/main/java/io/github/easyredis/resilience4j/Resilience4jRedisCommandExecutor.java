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
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;

import io.github.easyredis.core.exception.RedisFallbackRequiredException;
import io.github.easyredis.core.resilience.RedisCommandContext;
import io.github.easyredis.core.resilience.RedisCommandExecutor;
import io.github.easyredis.core.resilience.RedisFailurePolicy;
import io.github.easyredis.core.resilience.RedisFallbackContext;
import io.github.easyredis.core.resilience.RedisFallbackHandler;
import io.github.easyredis.core.resilience.RedisFallbackReason;

/**
 * {@link RedisCommandExecutor} backed by one Resilience4j {@link CircuitBreaker} per
 * logical Redis instance. Failures recorded while half-open therefore reopen the same
 * breaker and successful permitted calls close it again, following Resilience4j's state
 * machine rather than maintaining a parallel one.
 *
 * <p>
 * Fail-open is not a built-in default value: it invokes the explicitly supplied
 * {@link RedisFallbackHandler}. If none exists, {@link RedisFallbackRequiredException}
 * preserves the original failure as its cause. Fail-closed never invokes the handler.
 * </p>
 *
 * @author Easy Redis contributors
 */
public final class Resilience4jRedisCommandExecutor implements RedisCommandExecutor {

	private final CircuitBreakerRegistry circuitBreakerRegistry;

	private final RedisFailurePolicy failurePolicy;

	private final RedisFallbackHandler fallbackHandler;

	/**
	 * Create the decorator.
	 * @param circuitBreakerRegistry registry containing the rules for each instance
	 * @param failurePolicy fail-open or fail-closed behavior
	 * @param fallbackHandler business fallback, required only for fail-open
	 */
	public Resilience4jRedisCommandExecutor(CircuitBreakerRegistry circuitBreakerRegistry,
			RedisFailurePolicy failurePolicy, RedisFallbackHandler fallbackHandler) {
		if (circuitBreakerRegistry == null) {
			throw new IllegalArgumentException("circuitBreakerRegistry must not be null");
		}
		if (failurePolicy == null) {
			throw new IllegalArgumentException("failurePolicy must not be null");
		}
		this.circuitBreakerRegistry = circuitBreakerRegistry;
		this.failurePolicy = failurePolicy;
		this.fallbackHandler = fallbackHandler;
	}

	@Override
	public <T> T execute(RedisCommandContext context, Supplier<T> command) {
		try {
			return circuitBreaker(context).executeSupplier(command);
		}
		catch (CallNotPermittedException ex) {
			return handleFailure(context, RedisFallbackReason.CIRCUIT_OPEN, ex);
		}
		catch (RuntimeException ex) {
			return handleFailure(context, RedisFallbackReason.REDIS_FAILURE, ex);
		}
	}

	@Override
	public <T> CompletableFuture<T> executeAsync(RedisCommandContext context, Supplier<CompletionStage<T>> command) {
		CompletionStage<T> stage;
		try {
			stage = circuitBreaker(context).executeCompletionStage(command);
		}
		catch (CallNotPermittedException ex) {
			return failedOrFallback(context, RedisFallbackReason.CIRCUIT_OPEN, ex);
		}
		catch (RuntimeException ex) {
			return failedOrFallback(context, RedisFallbackReason.REDIS_FAILURE, ex);
		}
		CompletableFuture<T> result = new CompletableFuture<>();
		stage.whenComplete((value, failure) -> {
			if (failure == null) {
				result.complete(value);
				return;
			}
			Throwable actual = unwrap(failure);
			RedisFallbackReason reason = (actual instanceof CallNotPermittedException)
					? RedisFallbackReason.CIRCUIT_OPEN : RedisFallbackReason.REDIS_FAILURE;
			try {
				result.complete(handleFailure(context, reason, actual));
			}
			catch (Throwable fallbackFailure) {
				result.completeExceptionally(fallbackFailure);
			}
		});
		return result;
	}

	private CircuitBreaker circuitBreaker(RedisCommandContext context) {
		if (context == null) {
			throw new IllegalArgumentException("context must not be null");
		}
		return this.circuitBreakerRegistry.circuitBreaker(context.getInstanceName());
	}

	private <T> CompletableFuture<T> failedOrFallback(RedisCommandContext context, RedisFallbackReason reason,
			Throwable failure) {
		try {
			return CompletableFuture.completedFuture(handleFailure(context, reason, failure));
		}
		catch (Throwable fallbackFailure) {
			CompletableFuture<T> result = new CompletableFuture<>();
			result.completeExceptionally(fallbackFailure);
			return result;
		}
	}

	@SuppressWarnings("unchecked")
	private <T> T handleFailure(RedisCommandContext context, RedisFallbackReason reason, Throwable failure) {
		if (this.failurePolicy == RedisFailurePolicy.FAIL_CLOSED) {
			return rethrow(failure);
		}
		if (this.fallbackHandler == null) {
			throw new RedisFallbackRequiredException(context.getInstanceName(), context.getOperation(), failure);
		}
		RedisFallbackContext fallbackContext = new RedisFallbackContext(context, reason, failure);
		return (T) this.fallbackHandler.fallback(fallbackContext);
	}

	private static <T> T rethrow(Throwable failure) {
		if (failure instanceof RuntimeException) {
			throw (RuntimeException) failure;
		}
		if (failure instanceof Error) {
			throw (Error) failure;
		}
		throw new CompletionException(failure);
	}

	private static Throwable unwrap(Throwable failure) {
		Throwable current = failure;
		while (current instanceof CompletionException && current.getCause() != null) {
			current = current.getCause();
		}
		return current;
	}

}

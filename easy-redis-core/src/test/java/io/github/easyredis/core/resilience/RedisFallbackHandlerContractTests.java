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
package io.github.easyredis.core.resilience;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Core fallback SPI remains dependency-free and offers no implicit result.
 *
 * @author Easy Redis contributors
 */
class RedisFallbackHandlerContractTests {

	@Test
	void fallbackSpiHasNoDefaultMethodThatCouldManufactureNull() {
		Method[] methods = RedisFallbackHandler.class.getDeclaredMethods();
		assertThat(methods).hasSize(1);
		assertThat(methods[0].getName()).isEqualTo("fallback");
		assertThat(Modifier.isAbstract(methods[0].getModifiers())).isTrue();
		assertThat(methods[0].isDefault()).isFalse();
	}

	@Test
	void fallbackContextCarriesExplicitBusinessKeyWithoutPrintingIt() {
		RedisFallbackContext context = new RedisFallbackContext(
				RedisCommandContext.of("orders", "string.get", "sensitive-business-key"),
				RedisFallbackReason.REDIS_FAILURE, new IllegalStateException("unavailable"));

		assertThat(context.getBusinessKey()).isEqualTo("sensitive-business-key");
		assertThat(context.toString()).doesNotContain("sensitive-business-key");
	}

	@Test
	void directExecutorIsTransparentWhenNoResilienceModuleIsInstalled() {
		RedisCommandExecutor executor = RedisCommandExecutor.direct();
		RedisCommandContext context = RedisCommandContext.of("orders", "string.get");

		assertThat(executor.execute(context, () -> "redis-value")).isEqualTo("redis-value");
		assertThat(executor.executeAsync(context, () -> CompletableFuture.completedFuture("async-value")).join())
			.isEqualTo("async-value");
	}

}

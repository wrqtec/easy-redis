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

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * Extension point around the core Redis command path. Implementations can add circuit
 * breaking and explicit fallback handling without introducing a resilience dependency
 * into core. The default obtained from {@link #direct() direct} performs no decoration.
 *
 * @author Easy Redis contributors
 */
public interface RedisCommandExecutor {

	/**
	 * Execute a synchronous command.
	 * @param context command identity and optional business key
	 * @param command actual Redis command
	 * @param <T> command result type
	 * @return the command or explicitly declared fallback result
	 */
	<T> T execute(RedisCommandContext context, Supplier<T> command);

	/**
	 * Execute an asynchronous command and apply the same failure policy to both dispatch
	 * failures and asynchronous completion failures.
	 * @param context command identity and optional business key
	 * @param command actual Redis command
	 * @param <T> command result type
	 * @return a future with the command or explicitly declared fallback result
	 */
	<T> CompletableFuture<T> executeAsync(RedisCommandContext context, Supplier<CompletionStage<T>> command);

	/**
	 * Return the undecorated executor used when no optional resilience module is present.
	 * @return an executor that only invokes the supplied command
	 */
	static RedisCommandExecutor direct() {
		return DirectRedisCommandExecutor.INSTANCE;
	}

}

/**
 * Package-private zero-allocation-per-call direct implementation.
 */
final class DirectRedisCommandExecutor implements RedisCommandExecutor {

	static final DirectRedisCommandExecutor INSTANCE = new DirectRedisCommandExecutor();

	private DirectRedisCommandExecutor() {
	}

	@Override
	public <T> T execute(RedisCommandContext context, Supplier<T> command) {
		return command.get();
	}

	@Override
	public <T> CompletableFuture<T> executeAsync(RedisCommandContext context, Supplier<CompletionStage<T>> command) {
		return command.get().toCompletableFuture();
	}

}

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
package io.github.easyredis.core.ops;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import io.lettuce.core.api.StatefulConnection;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.ResultUnknownException;
import io.github.easyredis.core.resilience.RedisCommandContext;
import io.github.easyredis.core.resilience.RedisCommandExecutor;
import io.github.easyredis.core.retry.RetryMatrix.CommandCategory;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;
import io.github.easyredis.core.transport.SyncCommandTimeoutSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies that the optional decorator is on the real synchronous and asynchronous core
 * command path, while the direct executor leaves behavior unchanged.
 *
 * @author Easy Redis contributors
 */
class LettuceCommandExecutorResilienceTests {

	@Test
	void syncAndAsyncCommandsPassThroughInstalledDecorator() {
		RecordingExecutor decorator = new RecordingExecutor();
		LettuceCommandExecutor executor = new LettuceCommandExecutor(new StubFactory(), backpressure(),
				new WorkScopeManager("decorated"), RetrySettings.defaults(), Duration.ofSeconds(1), null, null,
				decorator);

		assertThat(executor.<String>execute("string.get", CommandCategory.PLAIN_READ, true, 1, connection -> "value"))
			.isEqualTo("decorated:value");
		assertThat(
				executor.executeAsync("string.get", true, 1, connection -> CompletableFuture.completedFuture("async"))
					.join())
			.isEqualTo("decorated:async");
		assertThat(decorator.operations).containsExactly("string.get", "string.get");
	}

	@Test
	void timeoutMarkersAreScopedToSyncAndManagedAsyncDispatches() {
		SyncCommandTimeoutSource source = new SyncCommandTimeoutSource(Duration.ofSeconds(1));
		LettuceCommandExecutor executor = new LettuceCommandExecutor(new StubFactory(), backpressure(),
				new WorkScopeManager("timeouts"), RetrySettings.defaults(), Duration.ofSeconds(1), null, null, null);
		AtomicLong observedDuringAsyncApply = new AtomicLong();

		assertThat(executor.<Long>execute("string.get", CommandCategory.PLAIN_READ, true, 1,
				connection -> source.getTimeout(null)))
			.isEqualTo(-1);
		assertThat(source.getTimeout(null)).isEqualTo(Duration.ofSeconds(1).toNanos());

		assertThat(executor.executeAsync("string.get", true, 1, connection -> {
			observedDuringAsyncApply.set(source.getTimeout(null));
			return CompletableFuture.completedFuture("ok");
		}).join()).isEqualTo("ok");
		assertThat(observedDuringAsyncApply.get()).isEqualTo(-1);
		assertThat(source.getTimeout(null)).isEqualTo(Duration.ofSeconds(1).toNanos());

		// Unmarked asynchronous work on other threads still sees the protocol timeout.
		assertThat(CompletableFuture.supplyAsync(() -> source.getTimeout(null)).join())
			.isEqualTo(Duration.ofSeconds(1).toNanos());

		assertThatThrownBy(() -> executor.executeAsync("string.get", true, 1, connection -> {
			throw new IllegalStateException("async dispatch failure");
		}).join()).isInstanceOf(CompletionException.class).hasCauseInstanceOf(IllegalStateException.class);
		assertThat(source.getTimeout(null)).isEqualTo(Duration.ofSeconds(1).toNanos());

		assertThatThrownBy(() -> executor.execute("string.set", CommandCategory.PLAIN_WRITE, false, 1, connection -> {
			throw new IllegalStateException("failure");
		})).isInstanceOf(ResultUnknownException.class).hasCauseInstanceOf(IllegalStateException.class);
		assertThat(source.getTimeout(null)).isEqualTo(Duration.ofSeconds(1).toNanos());
	}

	private static BackpressureGuard backpressure() {
		return new BackpressureGuard(CapacitySettings.builder().build(), "decorated");
	}

	private static final class RecordingExecutor implements RedisCommandExecutor {

		private final List<String> operations = new ArrayList<>();

		@Override
		public <T> T execute(RedisCommandContext context, Supplier<T> command) {
			this.operations.add(context.getOperation());
			@SuppressWarnings("unchecked")
			T result = (T) ("decorated:" + command.get());
			return result;
		}

		@Override
		public <T> CompletableFuture<T> executeAsync(RedisCommandContext context,
				Supplier<CompletionStage<T>> command) {
			this.operations.add(context.getOperation());
			return command.get().thenApply(value -> {
				@SuppressWarnings("unchecked")
				T decorated = (T) ("decorated:" + value);
				return decorated;
			}).toCompletableFuture();
		}

	}

	private static final class StubFactory implements EasyRedisConnectionFactory {

		private final StatefulConnection<byte[], byte[]> connection = stubConnection();

		@SuppressWarnings("unchecked")
		private static StatefulConnection<byte[], byte[]> stubConnection() {
			return (StatefulConnection<byte[], byte[]>) Proxy.newProxyInstance(
					LettuceCommandExecutorResilienceTests.class.getClassLoader(),
					new Class<?>[] { StatefulConnection.class }, (proxy, method, args) -> {
						throw new UnsupportedOperationException(method.getName());
					});
		}

		@Override
		public String getInstanceName() {
			return "decorated";
		}

		@Override
		public RedisMode getMode() {
			return RedisMode.STANDALONE;
		}

		@Override
		public StatefulConnection<byte[], byte[]> getConnection() {
			return this.connection;
		}

		@Override
		public StatefulConnection<byte[], byte[]> getReadConnection() {
			return this.connection;
		}

		@Override
		public io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
			throw new UnsupportedOperationException();
		}

		@Override
		public BlockingCommandPool getBlockingCommandPool() {
			throw new UnsupportedOperationException();
		}

		@Override
		public BlockingCommandPool getPipelinePool() {
			throw new UnsupportedOperationException();
		}

		@Override
		public void validate() {
		}

		@Override
		public void close() {
		}

	}

}

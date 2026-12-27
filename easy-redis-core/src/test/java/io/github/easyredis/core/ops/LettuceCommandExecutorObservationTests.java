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

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.ResultUnknownException;
import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.retry.RetryMatrix.CommandCategory;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Command-path tests for the dependency-free observation facade. No Redis server or
 * connection method is needed: command lambdas deliberately ignore the stub connection.
 *
 * @author Easy Redis contributors
 */
class LettuceCommandExecutorObservationTests {

	@Test
	void synchronousCommandActivatesObservationAndRestoresCaller() {
		RecordingObservation observation = new RecordingObservation();
		LettuceCommandExecutor executor = newExecutor(observation);
		RecordingCommand parent = observation.start("orders", "request");
		try (EasyRedisObservation.Scope ignored = parent.openScope()) {
			String value = executor.execute("string.get", CommandCategory.PLAIN_READ, true, 1, (connection) -> {
				assertThat(observation.current()).isSameAs(observation.commands.get(1));
				assertThat(observation.current().parent).isSameAs(parent);
				return "value";
			});
			assertThat(value).isEqualTo("value");
			assertThat(observation.current()).isSameAs(parent);
		}
		assertThat(observation.current()).isNull();
		RecordingCommand command = observation.commands.get(1);
		assertThat(command.instanceName).isEqualTo("orders");
		assertThat(command.operation).isEqualTo("string.get");
		assertThat(command.stopCount).isEqualTo(1);
		assertThat(command.errors).isEmpty();
	}

	@Test
	void synchronousFailureIsRecordedAndStopped() {
		RecordingObservation observation = new RecordingObservation();
		LettuceCommandExecutor executor = newExecutor(observation);
		IllegalStateException failure = new IllegalStateException("key=customer:42 must not leak");
		assertThatThrownBy(() -> executor.execute("string.set", CommandCategory.PLAIN_WRITE, false, 1, (connection) -> {
			throw failure;
		})).isInstanceOf(ResultUnknownException.class).hasCause(failure);
		RecordingCommand command = observation.commands.get(0);
		assertThat(command.errors).hasSize(1);
		assertThat(command.errors.get(0)).isInstanceOf(ResultUnknownException.class).hasCause(failure);
		assertThat(command.errors.get(0).getMessage()).doesNotContain("customer:42");
		assertThat(command.stopCount).isEqualTo(1);
		assertThat(observation.current()).isNull();
	}

	@Test
	void asynchronousCommandPropagatesAcrossDispatchAndCompletionThreads() throws Exception {
		RecordingObservation observation = new RecordingObservation();
		LettuceCommandExecutor executor = newExecutor(observation);
		CompletableFuture<String> gate = new CompletableFuture<>();
		RecordingCommand parent = observation.start("orders", "request");
		CompletableFuture<String> result;
		try (EasyRedisObservation.Scope ignored = parent.openScope()) {
			result = executor.executeAsync("string.get", true, 1, (connection) -> {
				assertThat(observation.current()).isSameAs(observation.commands.get(1));
				return gate;
			}, (value) -> {
				assertThat(observation.current()).isSameAs(observation.commands.get(1));
				return value.toUpperCase();
			});
			assertThat(observation.current()).isSameAs(parent);
		}
		RecordingCommand command = observation.commands.get(1);
		assertThat(command.parent).isSameAs(parent);
		CompletableFuture<String> dependent = result.thenApply((value) -> {
			assertThat(observation.current()).isSameAs(command);
			return value;
		});
		Thread worker = new Thread(() -> {
			assertThat(observation.current()).isNull();
			gate.complete("done");
			assertThat(observation.current()).isNull();
		}, "observation-test-worker");
		worker.start();
		worker.join(TimeUnit.SECONDS.toMillis(5));
		assertThat(worker.isAlive()).isFalse();
		assertThat(dependent.join()).isEqualTo("DONE");
		assertThat(command.stopCount).isEqualTo(1);
		assertThat(observation.current()).isNull();
	}

	@Test
	void asynchronousMappingFailureReleasesObservation() {
		RecordingObservation observation = new RecordingObservation();
		LettuceCommandExecutor executor = newExecutor(observation);
		IllegalArgumentException failure = new IllegalArgumentException("mapping failed");
		CompletableFuture<String> result = executor.executeAsync("string.get", true, 1,
				(connection) -> CompletableFuture.completedFuture("value"), (value) -> {
					throw failure;
				});
		assertThat(result).isCompletedExceptionally();
		assertThat(observation.commands.get(0).errors).containsExactly(failure);
		assertThat(observation.commands.get(0).stopCount).isEqualTo(1);
		assertThat(observation.current()).isNull();
	}

	@Test
	void asynchronousDispatchFailureReleasesObservation() {
		RecordingObservation observation = new RecordingObservation();
		LettuceCommandExecutor executor = newExecutor(observation);
		IllegalArgumentException failure = new IllegalArgumentException("dispatch failed");
		CompletableFuture<String> result = executor.executeAsync("string.set", false, 1, (connection) -> {
			throw failure;
		});
		assertThat(result).isCompletedExceptionally();
		assertThat(observation.commands.get(0).errors).containsExactly(failure);
		assertThat(observation.commands.get(0).stopCount).isEqualTo(1);
		assertThat(observation.current()).isNull();
	}

	@Test
	void noopBindingLeavesSyncAndAsyncExecutionUnchanged() {
		LettuceCommandExecutor executor = newExecutor(EasyRedisObservation.noop());
		String value = executor.execute("string.get", CommandCategory.PLAIN_READ, true, 1, (connection) -> "value");
		assertThat(value).isEqualTo("value");
		CompletableFuture<String> async = executor.executeAsync("string.get", true, 1,
				(connection) -> CompletableFuture.completedFuture("async"));
		assertThat(async.join()).isEqualTo("async");
	}

	private static LettuceCommandExecutor newExecutor(EasyRedisObservation observation) {
		BackpressureGuard backpressure = new BackpressureGuard(CapacitySettings.defaults(), "orders");
		return new LettuceCommandExecutor(new StubFactory(), backpressure, new WorkScopeManager("orders"),
				RetrySettings.defaults(), Duration.ofSeconds(1), null, null, null, observation);
	}

	private static final class RecordingObservation implements EasyRedisObservation {

		private final ThreadLocal<RecordingCommand> current = new ThreadLocal<>();

		private final List<RecordingCommand> commands = Collections.synchronizedList(new ArrayList<>());

		@Override
		public RecordingCommand start(String instanceName, String operation) {
			RecordingCommand command = new RecordingCommand(this, instanceName, operation, this.current.get());
			this.commands.add(command);
			return command;
		}

		private RecordingCommand current() {
			return this.current.get();
		}

	}

	private static final class RecordingCommand implements EasyRedisObservation.CommandObservation {

		private final RecordingObservation owner;

		private final String instanceName;

		private final String operation;

		private final RecordingCommand parent;

		private final List<Throwable> errors = new ArrayList<>();

		private volatile int stopCount;

		private RecordingCommand(RecordingObservation owner, String instanceName, String operation,
				RecordingCommand parent) {
			this.owner = owner;
			this.instanceName = instanceName;
			this.operation = operation;
			this.parent = parent;
		}

		@Override
		public EasyRedisObservation.Scope openScope() {
			RecordingCommand previous = this.owner.current.get();
			this.owner.current.set(this);
			return () -> {
				if (previous != null) {
					this.owner.current.set(previous);
				}
				else {
					this.owner.current.remove();
				}
			};
		}

		@Override
		public void error(Throwable error) {
			this.errors.add(error);
		}

		@Override
		public void stop() {
			this.stopCount++;
		}

	}

	private static final class StubFactory implements EasyRedisConnectionFactory {

		@Override
		public String getInstanceName() {
			return "orders";
		}

		@Override
		public RedisMode getMode() {
			return RedisMode.STANDALONE;
		}

		@Override
		public StatefulConnection<byte[], byte[]> getConnection() {
			return null;
		}

		@Override
		public StatefulConnection<byte[], byte[]> getReadConnection() {
			return null;
		}

		@Override
		public StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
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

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
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import io.lettuce.core.TransactionResult;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.exception.QueueFullException;
import io.github.easyredis.core.metrics.CommandOutcome;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettuceRedisTransaction} and the constrained
 * {@link TransactionCommands} view: MULTI/EXEC/DISCARD lifecycle, per-command outcomes
 * without rollback, key codec/serializer enforcement, cluster same-slot enforcement,
 * batch instrumentation, and connection hygiene.
 *
 * @author Easy Redis contributors
 */
class LettuceRedisTransactionTests {

	private final List<BlockingCommandPool> pools = new ArrayList<>();

	@AfterEach
	void tearDown() {
		for (BlockingCommandPool pool : this.pools) {
			pool.close();
		}
	}

	@Test
	void queuesViaViewAndExecutesMultiExec() {
		LettuceRedisPipelineTests.FakeConnection connection = connection()
			.respond("exec", CompletableFuture.completedFuture(okTransactionResult()))
			.respond("set", CompletableFuture.completedFuture("QUEUED"))
			.respond("incr", CompletableFuture.completedFuture(42L));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisTransaction transaction = newTransaction(pool, CapacitySettings.defaults());
		TransactionCommands commands = viewOf(transaction, pool);
		MultiHandle first = commands.set("user:1", "alice");
		MultiHandle second = commands.increment("counter");
		assertThat(connection.invocations).isEmpty();

		MultiResult result = transaction.exec();

		assertThat(result.size()).isEqualTo(2);
		assertThat(result.outcome(first)).isEqualTo(PipelineOutcome.SUCCESS);
		assertThat(result.value(first, String.class)).isEqualTo("QUEUED");
		assertThat(result.outcome(second)).isEqualTo(PipelineOutcome.SUCCESS);
		assertThat(result.value(second, Long.class)).isEqualTo(42L);
		assertThat(result.successCount()).isEqualTo(2);
		assertThat(result.isFullyResolved()).isTrue();
		assertThat(connection.invocations).containsSubsequence("multi", "set", "incr", "exec");
		assertThat(connection.invocations).doesNotContain("discard");
		assertThat(connection.isOpen()).isTrue();
	}

	@Test
	void encodesKeysThroughKeyCodecAndValuesThroughSerializer() {
		LettuceRedisPipelineTests.FakeConnection connection = connection()
			.respond("exec", CompletableFuture.completedFuture(okTransactionResult()))
			.respond("set", CompletableFuture.completedFuture("QUEUED"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisTransaction transaction = newTransaction(pool, CapacitySettings.defaults());
		viewOf(transaction, pool).set("user:1", "alice");

		transaction.exec();

		List<byte[][]> setArgs = connection.argsOf("set");
		assertThat(setArgs).hasSize(1);
		assertThat(setArgs.get(0)[0]).isEqualTo(OpsTestSupport.bytes("app:user:1"));
		assertThat(setArgs.get(0)[1]).isEqualTo(OpsTestSupport.bytes("S:alice"));
	}

	@Test
	void failedCommandInsideExecIsIsolated() {
		CompletableFuture<Object> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("boom"));
		LettuceRedisPipelineTests.FakeConnection connection = connection()
			.respond("exec", CompletableFuture.completedFuture(okTransactionResult()))
			.respond("set", CompletableFuture.completedFuture("QUEUED"))
			.respond("incr", failed);
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisTransaction transaction = newTransaction(pool, CapacitySettings.defaults());
		TransactionCommands commands = viewOf(transaction, pool);
		MultiHandle first = commands.set("user:1", "alice");
		MultiHandle second = commands.increment("counter");

		MultiResult result = transaction.exec();

		assertThat(result.outcome(first)).isEqualTo(PipelineOutcome.SUCCESS);
		assertThat(result.outcome(second)).isEqualTo(PipelineOutcome.FAILED);
		assertThat(result.error(second)).isInstanceOf(IllegalStateException.class);
		assertThat(result.successCount()).isEqualTo(1);
		assertThat(result.isFullyResolved()).isTrue();
		assertThat(connection.isOpen()).isTrue();
	}

	@Test
	void abortedExecMarksEverythingUnknownAndDiscardsConnection() {
		LettuceRedisPipelineTests.FakeConnection connection = connection()
			.respond("exec", new CompletableFuture<TransactionResult>())
			.respond("set", new CompletableFuture<Object>());
		BlockingCommandPool pool = poolOf(connection.proxy);
		CapacitySettings capacity = CapacitySettings.builder().pipelineDeadline(Duration.ofMillis(50)).build();
		LettuceRedisTransaction transaction = newTransaction(pool, capacity);
		MultiHandle handle = viewOf(transaction, pool).set("user:1", "alice");

		MultiResult result = transaction.exec();

		assertThat(result.outcome(handle)).isEqualTo(PipelineOutcome.UNKNOWN);
		assertThat(result.isFullyResolved()).isFalse();
		assertThat(connection.isOpen()).isFalse();
	}

	@Test
	void discardReturnsConnectionToThePool() {
		LettuceRedisPipelineTests.FakeConnection connection = connection()
			.respond("discard", CompletableFuture.completedFuture("OK"))
			.respond("get", CompletableFuture.completedFuture(null));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisTransaction transaction = newTransaction(pool, CapacitySettings.defaults());
		TransactionCommands commands = viewOf(transaction, pool);
		commands.get("user:1", String.class);

		transaction.discard();

		assertThat(connection.invocations).isEmpty();
		assertThat(connection.isOpen()).isTrue();
		assertThatIllegalStateException().isThrownBy(commands::ping);
	}

	@Test
	void closeDiscardsAnOpenTransaction() {
		LettuceRedisPipelineTests.FakeConnection connection = connection()
			.respond("discard", CompletableFuture.completedFuture("OK"))
			.respond("set", CompletableFuture.completedFuture("QUEUED"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisTransaction transaction = newTransaction(pool, CapacitySettings.defaults());
		viewOf(transaction, pool).set("user:1", "alice");

		transaction.close();
		transaction.close();

		assertThat(connection.invocations).isEmpty();
		assertThatIllegalStateException().isThrownBy(transaction::exec);
	}

	@Test
	void enqueuesAreRejectedAfterExec() {
		LettuceRedisPipelineTests.FakeConnection connection = connection()
			.respond("exec", CompletableFuture.completedFuture(okTransactionResult()))
			.respond("ping", CompletableFuture.completedFuture("QUEUED"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisTransaction transaction = newTransaction(pool, CapacitySettings.defaults());
		TransactionCommands commands = viewOf(transaction, pool);
		commands.ping();
		transaction.exec();

		assertThatIllegalStateException().isThrownBy(commands::ping);
	}

	@Test
	void enforcesCommandBudget() {
		LettuceRedisPipelineTests.FakeConnection connection = connection().respond("ping",
				CompletableFuture.completedFuture("QUEUED"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		CapacitySettings capacity = CapacitySettings.builder().maxPipelineCommands(1).build();
		LettuceRedisTransaction transaction = newTransaction(pool, capacity);
		TransactionCommands commands = viewOf(transaction, pool);
		commands.ping();

		assertThatThrownBy(commands::ping).isInstanceOf(QueueFullException.class);
	}

	@Test
	void rejectsCrossSlotKeysInClusterMode() {
		LettuceRedisPipelineTests.FakeClusterConnection connection = clusterConnection();
		connection.respond("get", CompletableFuture.completedFuture(null));
		BlockingCommandPool pool = poolOf(connection.clusterProxy);
		LettuceRedisTransaction transaction = newTransaction(pool, CapacitySettings.defaults(), RedisMode.CLUSTER);
		TransactionCommands commands = clusterViewOf(transaction, pool);
		commands.get("alpha", String.class);

		assertThatThrownBy(() -> commands.get("beta", String.class)).isInstanceOf(CrossSlotException.class);
		assertThat(connection.invocations).isEmpty();
	}

	@Test
	void acceptsHashTaggedKeysSharingOneSlotInClusterMode() {
		LettuceRedisPipelineTests.FakeClusterConnection connection = clusterConnection();
		connection.respond("exec", CompletableFuture.completedFuture(okTransactionResult()));
		connection.respond("get", CompletableFuture.completedFuture(null));
		BlockingCommandPool pool = poolOf(connection.clusterProxy);
		LettuceRedisTransaction transaction = newTransaction(pool, CapacitySettings.defaults(), RedisMode.CLUSTER);
		TransactionCommands commands = clusterViewOf(transaction, pool);
		commands.get("{user:42}.name", String.class);
		commands.get("{user:42}.email", String.class);

		MultiResult result = transaction.exec();

		assertThat(result.isFullyResolved()).isTrue();
	}

	@Test
	void recordsBatchMetrics() {
		LettuceRedisPipelineTests.RecordingMetrics metrics = new LettuceRedisPipelineTests.RecordingMetrics();
		LettuceRedisPipelineTests.FakeConnection connection = connection()
			.respond("exec", CompletableFuture.completedFuture(okTransactionResult()))
			.respond("ping", CompletableFuture.completedFuture("PONG"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisTransaction transaction = new LettuceRedisTransaction(factoryOf(pool), new WorkScopeManager("test"),
				CapacitySettings.defaults(), Duration.ofSeconds(5), executorOf(pool, metrics));
		viewOf(transaction, pool).ping();

		transaction.exec();

		assertThat(metrics.commands).containsExactly("transaction");
		assertThat(metrics.outcomes).containsExactly(CommandOutcome.SUCCESS);
	}

	private static LettuceRedisPipelineTests.FakeConnection connection() {
		return new LettuceRedisPipelineTests.FakeConnection().respond("multi", CompletableFuture.completedFuture("OK"));
	}

	private LettuceRedisTransaction newTransaction(BlockingCommandPool pool, CapacitySettings capacity) {
		return newTransaction(pool, capacity, RedisMode.STANDALONE);
	}

	private LettuceRedisTransaction newTransaction(BlockingCommandPool pool, CapacitySettings capacity,
			RedisMode mode) {
		return new LettuceRedisTransaction(factoryOf(pool, mode), new WorkScopeManager("test"), capacity,
				Duration.ofSeconds(5), executorOf(pool));
	}

	private TransactionCommands viewOf(LettuceRedisTransaction transaction, BlockingCommandPool pool) {
		return new LettuceTransactionCommands(transaction, "test", RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				OpsTestSupport.codec(), OpsTestSupport.stubSerializer(), TtlPolicy.defaults(), BigKeyPolicy.defaults(),
				new BigKeyWarningListener() {
				}, executorOf(pool));
	}

	private TransactionCommands clusterViewOf(LettuceRedisTransaction transaction, BlockingCommandPool pool) {
		return new LettuceTransactionCommands(transaction, "test", RedisMode.CLUSTER, CrossSlotPolicy.STRICT,
				OpsTestSupport.codec(), OpsTestSupport.stubSerializer(), TtlPolicy.defaults(), BigKeyPolicy.defaults(),
				new BigKeyWarningListener() {
				}, executorOf(pool));
	}

	private LettuceCommandExecutor executorOf(BlockingCommandPool pool) {
		return executorOf(pool, EasyRedisMetrics.noop());
	}

	private LettuceCommandExecutor executorOf(BlockingCommandPool pool, EasyRedisMetrics metrics) {
		return new LettuceCommandExecutor(factoryOf(pool),
				new BackpressureGuard(CapacitySettings.builder().maxInFlight(64).maxWaitingCallers(64).build(), "test"),
				new WorkScopeManager("test"), RetrySettings.defaults(), Duration.ofSeconds(5), metrics, null);
	}

	private BlockingCommandPool poolOf(StatefulConnection<byte[], byte[]> connection) {
		BlockingCommandPool pool = new BlockingCommandPool(() -> connection, 1, "test");
		this.pools.add(pool);
		return pool;
	}

	private static LettuceRedisPipelineTests.FakeClusterConnection clusterConnection() {
		LettuceRedisPipelineTests.FakeClusterConnection connection = new LettuceRedisPipelineTests.FakeClusterConnection();
		connection.respond("multi", CompletableFuture.completedFuture("OK"));
		return connection;
	}

	private EasyRedisConnectionFactory factoryOf(BlockingCommandPool pool) {
		return factoryOf(pool, RedisMode.STANDALONE);
	}

	private EasyRedisConnectionFactory factoryOf(BlockingCommandPool pool, RedisMode mode) {
		return new EasyRedisConnectionFactory() {
			@Override
			public StatefulConnection<byte[], byte[]> getConnection() {
				throw new UnsupportedOperationException();
			}

			@Override
			public StatefulConnection<byte[], byte[]> getReadConnection() {
				throw new UnsupportedOperationException();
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
				return pool;
			}

			@Override
			public void validate() {
			}

			@Override
			public void close() {
			}

			@Override
			public String getInstanceName() {
				return "test";
			}

			@Override
			public RedisMode getMode() {
				return mode;
			}
		};
	}

	private static TransactionResult okTransactionResult() {
		return new TransactionResult() {
			@Override
			public boolean wasDiscarded() {
				return false;
			}

			@Override
			public int size() {
				return 0;
			}

			@Override
			public boolean isEmpty() {
				return true;
			}

			@Override
			@SuppressWarnings("unchecked")
			public <T> T get(int index) {
				throw new UnsupportedOperationException();
			}

			@Override
			public Stream<Object> stream() {
				return Stream.empty();
			}

			@Override
			public Iterator<Object> iterator() {
				return Collections.emptyIterator();
			}
		};
	}

}

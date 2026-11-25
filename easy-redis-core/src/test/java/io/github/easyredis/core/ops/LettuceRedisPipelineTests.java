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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import io.lettuce.core.RedisFuture;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.api.async.RedisTransactionalAsyncCommands;
import io.lettuce.core.cluster.SlotHash;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.api.async.RedisAdvancedClusterAsyncCommands;
import io.lettuce.core.cluster.models.partitions.Partitions;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.exception.BigKeyRejectedException;
import io.github.easyredis.core.exception.QueueFullException;
import io.github.easyredis.core.exception.TtlRequiredException;
import io.github.easyredis.core.metrics.CommandOutcome;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.observability.SlowCommandLogger;
import io.github.easyredis.core.policy.BigKeyMode;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.RequireTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettuceRedisPipeline} and the constrained {@link PipelineCommands}
 * view: key codec/serializer enforcement, policy hooks, per-command outcomes, node
 * grouping, batch instrumentation, and connection hygiene.
 *
 * @author Easy Redis contributors
 */
class LettuceRedisPipelineTests {

	private final List<BlockingCommandPool> pools = new ArrayList<>();

	@AfterEach
	void tearDown() {
		for (BlockingCommandPool pool : this.pools) {
			pool.close();
		}
	}

	@Test
	void buffersViaViewAndFlushesOnceOnExecute() {
		FakeConnection connection = new FakeConnection()
			.respond("get", CompletableFuture.completedFuture(OpsTestSupport.bytes("S:alice")))
			.respond("set", CompletableFuture.completedFuture("OK"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		PipelineCommands commands = viewOf(pipeline, pool);
		PipelineHandle get = commands.get("user:1", String.class);
		PipelineHandle set = commands.set("user:2", "bob");

		PipelineResult result = pipeline.execute();

		assertThat(connection.autoFlushStates).containsExactly(false, true);
		assertThat(connection.flushCount).isEqualTo(1);
		assertThat(result.size()).isEqualTo(2);
		assertThat(result.outcome(get)).isEqualTo(PipelineOutcome.SUCCESS);
		assertThat(result.value(get, String.class)).isEqualTo("alice");
		assertThat(result.outcome(set)).isEqualTo(PipelineOutcome.SUCCESS);
		assertThat(result.value(set, String.class)).isEqualTo("OK");
		assertThat(result.isFullyResolved()).isTrue();
		assertThat(connection.isOpen()).isTrue();
	}

	@Test
	void encodesKeysThroughKeyCodecAndValuesThroughSerializer() {
		FakeConnection connection = new FakeConnection().respond("set", CompletableFuture.completedFuture("OK"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		viewOf(pipeline, pool).set("user:1", "alice");

		pipeline.execute();

		List<byte[][]> setArgs = connection.argsOf("set");
		assertThat(setArgs).hasSize(1);
		assertThat(setArgs.get(0)[0]).isEqualTo(OpsTestSupport.bytes("app:user:1"));
		assertThat(setArgs.get(0)[1]).isEqualTo(OpsTestSupport.bytes("S:alice"));
	}

	@Test
	void decodesValuesWithTheInstanceSerializer() {
		FakeConnection connection = new FakeConnection().respond("get",
				CompletableFuture.completedFuture(OpsTestSupport.bytes("S:alice")));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		PipelineHandle handle = viewOf(pipeline, pool).get("user:1", String.class);

		PipelineResult result = pipeline.execute();

		assertThat(result.value(handle, String.class)).isEqualTo("alice");
	}

	@Test
	void enqueuesAreRejectedAfterClose() {
		FakeConnection connection = new FakeConnection().respond("ping", CompletableFuture.completedFuture("PONG"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		PipelineCommands commands = viewOf(pipeline, pool);

		pipeline.close();

		assertThatIllegalStateException().isThrownBy(commands::ping);
	}

	@Test
	void enforcesCommandBudget() {
		FakeConnection connection = new FakeConnection().respond("ping", CompletableFuture.completedFuture("PONG"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		CapacitySettings capacity = CapacitySettings.builder().maxPipelineCommands(1).build();
		LettuceRedisPipeline pipeline = newPipeline(pool, capacity);
		PipelineCommands commands = viewOf(pipeline, pool);
		commands.ping();

		assertThatThrownBy(commands::ping).isInstanceOf(QueueFullException.class);
	}

	@Test
	void enforcesByteBudget() {
		FakeConnection connection = new FakeConnection().respond("set", CompletableFuture.completedFuture("OK"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		CapacitySettings capacity = CapacitySettings.builder().maxPipelineBytes(64).build();
		LettuceRedisPipeline pipeline = newPipeline(pool, capacity);
		PipelineCommands commands = viewOf(pipeline, pool);

		assertThatThrownBy(() -> commands.set("user:1", repeat('x', 100))).isInstanceOf(QueueFullException.class);
	}

	@Test
	void rejectsTtlLessWriteUnderRequireTtlPolicy() {
		FakeConnection connection = new FakeConnection().respond("set", CompletableFuture.completedFuture("OK"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		TtlPolicy ttl = TtlPolicy.of(RequireTtlMode.REJECT, ExistingTtlMode.PRESERVE);
		PipelineCommands commands = viewOf(pipeline, pool, ttl, BigKeyPolicy.defaults());

		assertThatThrownBy(() -> commands.set("user:1", "alice")).isInstanceOf(TtlRequiredException.class);

		PipelineHandle handle = commands.set("user:1", "alice", Duration.ofMinutes(5));
		PipelineResult result = pipeline.execute();
		assertThat(result.outcome(handle)).isEqualTo(PipelineOutcome.SUCCESS);
		List<byte[][]> setArgs = connection.argsOf("set");
		assertThat(setArgs).hasSize(1);
		assertThat(setArgs.get(0)[0]).isEqualTo(OpsTestSupport.bytes("app:user:1"));
	}

	@Test
	void rejectsBigValueUnderBigKeyPolicy() {
		FakeConnection connection = new FakeConnection().respond("set", CompletableFuture.completedFuture("OK"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		BigKeyPolicy bigKey = BigKeyPolicy.builder().mode(BigKeyMode.REJECT).stringThresholdBytes(8).build();
		PipelineCommands commands = viewOf(pipeline, pool, TtlPolicy.defaults(), bigKey);

		assertThatThrownBy(() -> commands.set("user:1", "0123456789")).isInstanceOf(BigKeyRejectedException.class);
	}

	@Test
	void failedCommandIsIsolated() {
		CompletableFuture<Object> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("boom"));
		FakeConnection connection = new FakeConnection()
			.respond("get", CompletableFuture.completedFuture(OpsTestSupport.bytes("S:alice")))
			.respond("set", failed);
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		PipelineCommands commands = viewOf(pipeline, pool);
		PipelineHandle get = commands.get("user:1", String.class);
		PipelineHandle set = commands.set("user:2", "bob");

		PipelineResult result = pipeline.execute();

		assertThat(result.outcome(get)).isEqualTo(PipelineOutcome.SUCCESS);
		assertThat(result.outcome(set)).isEqualTo(PipelineOutcome.FAILED);
		assertThat(result.error(set)).isInstanceOf(IllegalStateException.class);
		assertThat(result.successCount()).isEqualTo(1);
		assertThat(result.isFullyResolved()).isTrue();
		assertThat(connection.isOpen()).isTrue();
	}

	@Test
	void unresolvedCommandBecomesUnknownAndDiscardsConnection() {
		FakeConnection connection = new FakeConnection().respond("get", new CompletableFuture<>());
		BlockingCommandPool pool = poolOf(connection.proxy);
		CapacitySettings capacity = CapacitySettings.builder().pipelineDeadline(Duration.ofMillis(50)).build();
		LettuceRedisPipeline pipeline = newPipeline(pool, capacity);
		PipelineHandle handle = viewOf(pipeline, pool).get("user:1", String.class);

		PipelineResult result = pipeline.execute();

		assertThat(result.outcome(handle)).isEqualTo(PipelineOutcome.UNKNOWN);
		assertThat(result.isFullyResolved()).isFalse();
		assertThat(connection.flushCount).isEqualTo(1);
		assertThat(connection.isOpen()).isFalse();
	}

	@Test
	void nonClusterEntriesShareTheInstanceNodeLabel() {
		FakeConnection connection = new FakeConnection().respond("ping", CompletableFuture.completedFuture("PONG"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		PipelineCommands commands = viewOf(pipeline, pool);
		PipelineHandle first = commands.ping();
		PipelineHandle second = commands.ping();

		PipelineResult result = pipeline.execute();

		assertThat(result.node(first)).isEqualTo("redis.internal:6379");
		assertThat(result.node(second)).isEqualTo("redis.internal:6379");
		Map<String, List<PipelineHandle>> byNode = result.groupByNode();
		assertThat(byNode).containsOnlyKeys("redis.internal:6379");
		assertThat(byNode.get("redis.internal:6379")).containsExactly(first, second);
	}

	@Test
	void clusterEntriesAreGroupedByOwningNodeId() {
		FakeClusterConnection connection = new FakeClusterConnection();
		connection.respond("get", CompletableFuture.completedFuture(null));
		int slotA = SlotHash.getSlot("app:key-a");
		int slotB = SlotHash.getSlot("app:key-b");
		assertThat(slotA).isNotEqualTo(slotB);
		RedisClusterNode nodeA = new RedisClusterNode();
		nodeA.setNodeId("node-a");
		nodeA.setSlots(Collections.singletonList(slotA));
		RedisClusterNode nodeB = new RedisClusterNode();
		nodeB.setNodeId("node-b");
		nodeB.setSlots(Collections.singletonList(slotB));
		connection.partitions.add(nodeA);
		connection.partitions.add(nodeB);
		BlockingCommandPool pool = poolOf(connection.clusterProxy);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults());
		PipelineCommands commands = viewOf(pipeline, pool);
		PipelineHandle a = commands.get("key-a", String.class);
		PipelineHandle b = commands.get("key-b", String.class);

		PipelineResult result = pipeline.execute();

		assertThat(result.node(a)).isEqualTo("node-a");
		assertThat(result.node(b)).isEqualTo("node-b");
		Map<String, List<PipelineHandle>> byNode = result.groupByNode();
		assertThat(byNode).containsOnlyKeys("node-a", "node-b");
		assertThat(byNode.get("node-a")).containsExactly(a);
		assertThat(byNode.get("node-b")).containsExactly(b);
	}

	@Test
	void recordsBatchMetricsOnSuccess() {
		RecordingMetrics metrics = new RecordingMetrics();
		FakeConnection connection = new FakeConnection().respond("ping", CompletableFuture.completedFuture("PONG"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceCommandExecutor executor = executorOf(pool, metrics, null);
		LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults(), executor);
		viewOf(pipeline, pool).ping();

		pipeline.execute();

		assertThat(metrics.commands).containsExactly("pipeline");
		assertThat(metrics.outcomes).containsExactly(CommandOutcome.SUCCESS);
	}

	@Test
	void recordsBatchMetricsOnUnknown() {
		RecordingMetrics metrics = new RecordingMetrics();
		FakeConnection connection = new FakeConnection().respond("get", new CompletableFuture<>());
		BlockingCommandPool pool = poolOf(connection.proxy);
		CapacitySettings capacity = CapacitySettings.builder().pipelineDeadline(Duration.ofMillis(50)).build();
		LettuceRedisPipeline pipeline = newPipeline(pool, capacity, executorOf(pool, metrics, null));
		viewOf(pipeline, pool).get("user:1", String.class);

		pipeline.execute();

		assertThat(metrics.commands).containsExactly("pipeline");
		assertThat(metrics.outcomes).containsExactly(CommandOutcome.UNKNOWN);
	}

	@Test
	void recordsSlowCommandThroughSlowLog() {
		RecordingMetrics metrics = new RecordingMetrics();
		SlowLogSettings settings = SlowLogSettings.builder().enabled(true).threshold(Duration.ofMillis(1)).build();
		SlowCommandLogger slowLog = new SlowCommandLogger(settings, "test", event -> {
		});
		try {
			CompletableFuture<Object> slow = CompletableFuture.supplyAsync(() -> {
				long end = System.nanoTime() + 30_000_000L;
				while (System.nanoTime() < end) {
					// spin to keep the batch above the one-millisecond slow threshold
				}
				return OpsTestSupport.bytes("S:PONG");
			});
			FakeConnection connection = new FakeConnection().respond("ping", slow);
			BlockingCommandPool pool = poolOf(connection.proxy);
			LettuceRedisPipeline pipeline = newPipeline(pool, CapacitySettings.defaults(),
					executorOf(pool, metrics, slowLog));
			viewOf(pipeline, pool).ping();

			pipeline.execute();

			assertThat(metrics.commands).containsExactly("pipeline");
			assertThat(metrics.slowCommands).containsExactly("pipeline");
		}
		finally {
			slowLog.close();
		}
	}

	@Test
	void handleFromAnotherResultIsRejected() {
		FakeConnection connection = new FakeConnection().respond("ping", CompletableFuture.completedFuture("PONG"));
		BlockingCommandPool pool = poolOf(connection.proxy);
		LettuceRedisPipeline first = newPipeline(pool, CapacitySettings.defaults());
		PipelineHandle firstHandle = viewOf(first, pool).ping();
		PipelineResult firstResult = first.execute();
		LettuceRedisPipeline second = newPipeline(pool, CapacitySettings.defaults());
		PipelineHandle secondHandle = viewOf(second, pool).ping();
		second.execute();

		assertThat(firstResult.value(firstHandle, String.class)).isEqualTo("PONG");
		assertThatIllegalArgumentException().isThrownBy(() -> firstResult.value(secondHandle, String.class));
	}

	private static String repeat(char c, int count) {
		StringBuilder builder = new StringBuilder(count);
		for (int i = 0; i < count; i++) {
			builder.append(c);
		}
		return builder.toString();
	}

	private LettuceRedisPipeline newPipeline(BlockingCommandPool pool, CapacitySettings capacity) {
		return newPipeline(pool, capacity, executorOf(pool));
	}

	private LettuceRedisPipeline newPipeline(BlockingCommandPool pool, CapacitySettings capacity,
			LettuceCommandExecutor executor) {
		return new LettuceRedisPipeline(factoryOf(pool), new WorkScopeManager("test"), capacity, Duration.ofSeconds(5),
				"redis.internal:6379", executor);
	}

	private PipelineCommands viewOf(LettuceRedisPipeline pipeline, BlockingCommandPool pool) {
		return viewOf(pipeline, pool, TtlPolicy.defaults(), BigKeyPolicy.defaults());
	}

	private PipelineCommands viewOf(LettuceRedisPipeline pipeline, BlockingCommandPool pool, TtlPolicy ttlPolicy,
			BigKeyPolicy bigKeyPolicy) {
		return new LettucePipelineCommands(pipeline, "test", RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				OpsTestSupport.codec(), OpsTestSupport.stubSerializer(), ttlPolicy, bigKeyPolicy,
				new BigKeyWarningListener() {
				}, executorOf(pool));
	}

	private LettuceCommandExecutor executorOf(BlockingCommandPool pool) {
		return executorOf(pool, EasyRedisMetrics.noop(), null);
	}

	private LettuceCommandExecutor executorOf(BlockingCommandPool pool, EasyRedisMetrics metrics,
			SlowCommandLogger slowLog) {
		return new LettuceCommandExecutor(factoryOf(pool),
				new BackpressureGuard(CapacitySettings.builder().maxInFlight(64).maxWaitingCallers(64).build(), "test"),
				new WorkScopeManager("test"), RetrySettings.defaults(), Duration.ofSeconds(5), metrics, slowLog);
	}

	private BlockingCommandPool poolOf(StatefulConnection<byte[], byte[]> connection) {
		BlockingCommandPool pool = new BlockingCommandPool(() -> connection, 1, "test");
		this.pools.add(pool);
		return pool;
	}

	private EasyRedisConnectionFactory factoryOf(BlockingCommandPool pool) {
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
				return RedisMode.STANDALONE;
			}
		};
	}

	/**
	 * Scriptable fake connection backed by JDK proxies: async commands resolve to
	 * scripted futures while invocation order, arguments, auto-flush transitions, and
	 * flush/close calls are recorded.
	 */
	static class FakeConnection {

		final Map<String, CompletableFuture<?>> script = new LinkedHashMap<>();

		final List<Boolean> autoFlushStates = new ArrayList<>();

		final List<String> invocations = new ArrayList<>();

		final List<Object[]> arguments = new ArrayList<>();

		int flushCount;

		volatile boolean open = true;

		final StatefulRedisConnection<byte[], byte[]> proxy;

		FakeConnection() {
			this.proxy = createProxy(StatefulRedisConnection.class);
		}

		@SuppressWarnings("unchecked")
		final <T extends StatefulConnection<byte[], byte[]>> T createProxy(Class<T> type) {
			return (T) Proxy.newProxyInstance(FakeConnection.class.getClassLoader(), new Class<?>[] { type },
					(p, method, args) -> handle(method.getName(), args));
		}

		Object handle(String name, Object[] args) {
			switch (name) {
				case "setAutoFlushCommands":
					this.autoFlushStates.add((Boolean) args[0]);
					return null;
				case "flushCommands":
					this.flushCount++;
					return null;
				case "close":
					this.open = false;
					return null;
				case "isOpen":
					return this.open;
				case "async":
					return asyncProxy();
				case "setTimeout":
					return null;
				case "getTimeout":
					return Duration.ofSeconds(60);
				case "toString":
					return "fake-connection";
				default:
					return handleConnectionCall(name, args);
			}
		}

		Object asyncProxy() {
			return Proxy.newProxyInstance(FakeConnection.class.getClassLoader(), asyncApiTypes(), (p, method, args) -> {
				this.invocations.add(method.getName());
				this.arguments.add((args != null) ? args : new Object[0]);
				CompletableFuture<?> future = this.script.get(method.getName());
				return redisFuture((future != null) ? future : CompletableFuture.completedFuture(null));
			});
		}

		Class<?>[] asyncApiTypes() {
			return new Class<?>[] { asyncApiType() };
		}

		Class<?> asyncApiType() {
			return RedisAsyncCommands.class;
		}

		Object handleConnectionCall(String name, Object[] args) {
			throw new UnsupportedOperationException(name);
		}

		FakeConnection respond(String method, CompletableFuture<?> future) {
			this.script.put(method, future);
			return this;
		}

		boolean isOpen() {
			return this.open;
		}

		List<byte[][]> argsOf(String method) {
			List<byte[][]> result = new ArrayList<>();
			for (int i = 0; i < this.invocations.size(); i++) {
				if (this.invocations.get(i).equals(method)) {
					List<byte[]> bytes = new ArrayList<>();
					collectBytes(this.arguments.get(i), bytes);
					result.add(bytes.toArray(new byte[0][]));
				}
			}
			return result;
		}

		private static void collectBytes(Object[] args, List<byte[]> out) {
			for (Object arg : args) {
				if (arg instanceof byte[]) {
					out.add((byte[]) arg);
				}
				else if (arg instanceof byte[][]) {
					for (byte[] nested : (byte[][]) arg) {
						out.add(nested);
					}
				}
			}
		}

		@SuppressWarnings("unchecked")
		static <T> RedisFuture<T> redisFuture(CompletableFuture<?> future) {
			return (RedisFuture<T>) Proxy.newProxyInstance(FakeConnection.class.getClassLoader(),
					new Class<?>[] { RedisFuture.class }, (p, method, args) -> method.invoke(future, args));
		}

	}

	/**
	 * Fake cluster connection carrying a scripted {@link Partitions} topology.
	 */
	static final class FakeClusterConnection extends FakeConnection {

		final Partitions partitions = new Partitions();

		final StatefulRedisClusterConnection<byte[], byte[]> clusterProxy;

		FakeClusterConnection() {
			this.clusterProxy = createProxy(StatefulRedisClusterConnection.class);
		}

		@Override
		Class<?> asyncApiType() {
			return RedisAdvancedClusterAsyncCommands.class;
		}

		@Override
		Class<?>[] asyncApiTypes() {
			// lettuce's real cluster async API exposes no MULTI/EXEC; the fake adds the
			// transactional surface so enqueue-time same-slot enforcement is exercisable
			return new Class<?>[] { RedisAdvancedClusterAsyncCommands.class, RedisTransactionalAsyncCommands.class };
		}

		@Override
		Object handleConnectionCall(String name, Object[] args) {
			if (name.equals("getPartitions")) {
				return this.partitions;
			}
			throw new UnsupportedOperationException(name);
		}

	}

	/**
	 * Metrics sink recording every batch observation in order.
	 */
	static final class RecordingMetrics implements EasyRedisMetrics {

		final List<String> commands = new ArrayList<>();

		final List<CommandOutcome> outcomes = new ArrayList<>();

		final List<Duration> elapsed = new ArrayList<>();

		final List<String> slowCommands = new ArrayList<>();

		@Override
		public void recordCommand(String command, CommandOutcome outcome, Duration elapsed) {
			this.commands.add(command);
			this.outcomes.add(outcome);
			this.elapsed.add(elapsed);
		}

		@Override
		public void recordSlowCommand(String command) {
			this.slowCommands.add(command);
		}

	}

}

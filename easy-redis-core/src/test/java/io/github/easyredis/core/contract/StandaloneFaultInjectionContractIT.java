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
package io.github.easyredis.core.contract;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.ShutdownSettings;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.QueueFullException;
import io.github.easyredis.core.exception.ResultUnknownException;
import io.github.easyredis.core.exception.ScopeInvalidatedException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.metrics.EasyRedisMeters;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.metrics.MicrometerEasyRedisMetrics;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.ContainerSocketAddressResolver;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.resource.DefaultClientResources;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Toxiproxy faults with metrics, backpressure and shutdown state assertions. */
class StandaloneFaultInjectionContractIT {

	private static final String INSTANCE = "standalone-fault";

	private static Set<Long> baselineThreads;

	private static RedisTestEnvironment environment;

	private static EasyRedisInstanceConfig config;

	private static io.lettuce.core.resource.ClientResources lettuceResources;

	private static LettuceConnectionFactory factory;

	private static SimpleMeterRegistry registry;

	private static EasyRedisMetrics metrics;

	private static BackpressureGuard backpressure;

	private static DefaultEasyRedisClient client;

	private static String masterId;

	@BeforeAll
	static void startEnvironment() {
		baselineThreads = resourceThreadIds();
		environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).toxiproxyEnabled(true).build());
		RedisNode master = environment.getTopology().getMaster();
		masterId = master.getId();
		config = EasyRedisInstanceConfig.builder(INSTANCE, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(
					RedisNodeAddress.of(master.getClientEndpoint().getHost(), master.getClientEndpoint().getPort())))
			.commandTimeout(Duration.ofSeconds(2))
			.capacity(CapacitySettings.builder().maxInFlight(1).maxWaitingCallers(1).build())
			.keyPrefix("fault:")
			.build();
		lettuceResources = DefaultClientResources.builder()
			.socketAddressResolver(new ContainerSocketAddressResolver(environment.getTopology().addressResolver()))
			.build();
		factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(lettuceResources));
		registry = new SimpleMeterRegistry();
		metrics = new MicrometerEasyRedisMetrics(registry, INSTANCE, MetricsSettings.defaults());
		client = newClient(config, metrics);
		factory.validate();
	}

	@AfterAll
	static void closeEnvironment() throws Exception {
		if (client != null) {
			client.close();
		}
		if (factory != null) {
			factory.close();
		}
		if (lettuceResources != null) {
			lettuceResources.shutdown(0, 5, TimeUnit.SECONDS);
		}
		if (environment != null) {
			environment.close();
		}
		awaitNoNewResourceThreads();
		assertThat(gaugeValue(EasyRedisMeters.BACKPRESSURE_IN_FLIGHT)).isZero();
		assertThat(gaugeValue(EasyRedisMeters.BACKPRESSURE_WAITING)).isZero();
	}

	@BeforeEach
	void recoverBeforeTest() throws Exception {
		recoverProxy();
		awaitRecovered(client, "recovery-before", 1);
	}

	@AfterEach
	void recoverAfterTest() throws Exception {
		recoverProxy();
	}

	@Test
	void disconnectingAnInFlightCommandHasUnknownResultAndRecoveryBoundary() throws Exception {
		client.string().set("disconnect-key", "before");
		double unknownBefore = unknownCount("string.set");
		CompletableFuture<Throwable> failure = new CompletableFuture<>();
		environment.faults().addLatency(masterId, Duration.ofSeconds(5));
		CompletableFuture<?> command = CompletableFuture.runAsync(() -> {
			try {
				client.string().set("disconnect-key", "during");
				failure.complete(null);
			}
			catch (RuntimeException ex) {
				failure.complete(ex);
			}
		});
		Thread.sleep(150);
		environment.faults().partition(masterId);
		command.join();
		assertThat(failure.join()).isInstanceOf(ResultUnknownException.class)
			.hasFieldOrPropertyWithValue("errorCode", EasyRedisErrorCode.RESULT_UNKNOWN);
		assertThat(unknownCount("string.set")).isEqualTo(unknownBefore + 1);

		recoverProxy();
		awaitRecovered(client, "disconnect-key", 1);
		assertThat(client.string().get("disconnect-key", String.class)).isIn("before", "during");
	}

	@Test
	void injectedLatencyDrivesClientTimeoutAndUnknownMetric() throws Exception {
		double unknownBefore = commandCount("string.get", "unknown");
		client.string().set("latency-key", "value");
		environment.faults().addLatency(masterId, Duration.ofSeconds(5));
		try {
			assertThatThrownBy(() -> client.string().get("latency-key", String.class))
				.isInstanceOf(ResultUnknownException.class)
				.hasFieldOrPropertyWithValue("errorCode", EasyRedisErrorCode.RESULT_UNKNOWN);
		}
		finally {
			recoverProxy();
		}
		awaitRecovered(client, "latency-key", 1);
		assertThat(commandCount("string.get", "unknown")).isEqualTo(unknownBefore + 1);
	}

	@Test
	void injectedLatencyStillExpiresAsynchronousProtocolCommand() throws Exception {
		client.string().set("async-latency-key", "value");
		environment.faults().addLatency(masterId, Duration.ofSeconds(5));
		try {
			CompletableFuture<String> pending = client.async().string().get("async-latency-key", String.class);
			assertThatThrownBy(() -> pending.get(4, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
				.hasCauseInstanceOf(RedisCommandTimeoutException.class);
		}
		finally {
			recoverProxy();
		}
		awaitRecovered(client, "async-latency-key", 1);
	}

	@Test
	void reconnectMakesNewCommandsSucceedAfterConnectionIsRestored() throws Exception {
		environment.faults().partition(masterId);
		assertThatThrownBy(() -> client.string().get("recovery-key", String.class))
			.isInstanceOf(ResultUnknownException.class)
			.hasFieldOrPropertyWithValue("errorCode", EasyRedisErrorCode.RESULT_UNKNOWN);

		recoverProxy();
		awaitRecovered(client, "recovery-key", 1);
	}

	@Test
	void timedOutIncrementExecutesOnceAndIsNeverBlindlyReplayed() throws Exception {
		client.keys().delete("unknown-incr");
		double unknownBefore = unknownCount("string.increment");
		AtomicInteger applicationAttempts = new AtomicInteger();
		environment.faults().addLatency(masterId, Duration.ofSeconds(5));
		try {
			assertThatThrownBy(() -> {
				applicationAttempts.incrementAndGet();
				client.string().increment("unknown-incr");
			}).isInstanceOf(ResultUnknownException.class)
				.hasFieldOrPropertyWithValue("errorCode", EasyRedisErrorCode.RESULT_UNKNOWN);
		}
		finally {
			recoverProxy();
		}
		awaitRecovered(client, "unknown-incr", 1);
		Thread.sleep(250);
		assertThat(rawValue("unknown-incr")).isEqualTo("1");
		assertThat(applicationAttempts).hasValue(1);
		assertThat(unknownCount("string.increment")).isEqualTo(unknownBefore + 1);
	}

	@Test
	void saturatedInFlightWindowRejectsNewWorkAndReturnsToBaseline() throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			environment.faults().addLatency(masterId, Duration.ofSeconds(5));
			// A single common-pool worker can run the blocking command and starve its
			// waiter.
			CompletableFuture<String> first = CompletableFuture
				.supplyAsync(() -> client.string().get("bp-key", String.class), executor);
			CompletableFuture<String> second = CompletableFuture
				.supplyAsync(() -> client.string().get("bp-waiting", String.class), executor);
			try {
				awaitGauge(EasyRedisMeters.BACKPRESSURE_IN_FLIGHT, 1);
				awaitGauge(EasyRedisMeters.BACKPRESSURE_WAITING, 1);
				assertThat(gaugeValue(EasyRedisMeters.BACKPRESSURE_QUEUED_BYTES)).isPositive();
				assertThatThrownBy(() -> client.string().get("bp-rejected", String.class))
					.isInstanceOf(QueueFullException.class);
				assertThat(gaugeValue(EasyRedisMeters.BACKPRESSURE_IN_FLIGHT)).isEqualTo(1);
			}
			finally {
				recoverProxy();
			}
			assertThat(first.get(5, TimeUnit.SECONDS)).isNull();
			assertThat(second.get(5, TimeUnit.SECONDS)).isNull();
			assertThat(backpressure.getWaitingCallers()).isZero();
			assertThat(backpressure.getQueuedBytes()).isZero();
			awaitGauge(EasyRedisMeters.BACKPRESSURE_IN_FLIGHT, 0);
			awaitGauge(EasyRedisMeters.BACKPRESSURE_WAITING, 0);
			awaitGauge(EasyRedisMeters.BACKPRESSURE_QUEUED_BYTES, 0);
			client.string().set("bp-recovered", "ok");
			assertThat(client.string().get("bp-recovered", String.class)).isEqualTo("ok");
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	void applicationCloseDrainsRealCommandAndRejectsNewWork() throws Exception {
		DefaultEasyRedisClient draining = newClient(config);
		client.keys().delete("drain-key");
		environment.faults().addLatency(masterId, Duration.ofSeconds(5));
		CompletableFuture<Long> command = CompletableFuture.supplyAsync(() -> draining.string().increment("drain-key"));
		Thread.sleep(150);
		CompletableFuture<Void> closing = CompletableFuture.runAsync(draining::close);
		awaitClosed(draining);
		try {
			assertThatThrownBy(() -> draining.string().get("drain-key", String.class))
				.isInstanceOf(ScopeInvalidatedException.class);
			assertThat(closing).isNotDone();
		}
		finally {
			recoverProxy();
		}
		assertThat(command.get(5, TimeUnit.SECONDS)).isEqualTo(1);
		closing.get(5, TimeUnit.SECONDS);
		assertThat(draining.shutdownReport().isDrainedCleanly()).isTrue();
		assertThat(rawValue("drain-key")).isEqualTo("1");
	}

	@Test
	void applicationDrainTimeoutIsExplicitlyDirty() throws Exception {
		EasyRedisInstanceConfig shortDrain = EasyRedisInstanceConfig.builder(INSTANCE, RedisMode.STANDALONE)
			.nodes(config.getNodes())
			.commandTimeout(Duration.ofSeconds(2))
			.capacity(config.getCapacity())
			.shutdown(ShutdownSettings.builder().drainTimeout(Duration.ofMillis(100)).build())
			.keyPrefix("fault:")
			.build();
		DefaultEasyRedisClient draining = newClient(shortDrain);
		client.keys().delete("dirty-drain-key");
		environment.faults().addLatency(masterId, Duration.ofSeconds(5));
		CompletableFuture<Long> command = CompletableFuture
			.supplyAsync(() -> draining.string().increment("dirty-drain-key"));
		try {
			Thread.sleep(150);
			draining.close();
			assertThat(draining.shutdownReport().isDrainedCleanly()).isFalse();
			assertThatThrownBy(command::join).isInstanceOf(CompletionException.class)
				.hasCauseInstanceOf(ResultUnknownException.class);
			assertThatThrownBy(() -> draining.string().get("dirty-drain-key", String.class))
				.isInstanceOf(ScopeInvalidatedException.class);
		}
		finally {
			recoverProxy();
		}
	}

	private static String rawValue(String logicalKey) {
		StatefulRedisConnection<byte[], byte[]> connection = (StatefulRedisConnection<byte[], byte[]>) factory
			.getConnection();
		byte[] key = KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()).encode(logicalKey);
		byte[] value = connection.sync().get(key);
		return (value != null) ? new String(value, StandardCharsets.UTF_8) : null;
	}

	private static DefaultEasyRedisClient newClient(EasyRedisInstanceConfig clientConfig) {
		return newClient(clientConfig, EasyRedisMetrics.noop());
	}

	private static DefaultEasyRedisClient newClient(EasyRedisInstanceConfig clientConfig,
			EasyRedisMetrics clientMetrics) {
		BackpressureGuard guard = new BackpressureGuard(clientConfig.getCapacity(), clientConfig.getName());
		if (clientMetrics == metrics) {
			backpressure = guard;
		}
		return new DefaultEasyRedisClient(factory, clientConfig,
				KeyCodec.of(clientConfig.getKeyPrefix(), clientConfig.getChannelPrefix()),
				CoreContractSerializer.INSTANCE, new WorkScopeManager(clientConfig.getName()), guard,
				RetrySettings.defaults(), new BigKeyWarningListener() {
				}, clientMetrics, null);
	}

	private static void recoverProxy() {
		environment.faults().reconnect(masterId);
		environment.faults().clearLatency(masterId);
	}

	private static void awaitRecovered(DefaultEasyRedisClient candidate, String key, int attempts) throws Exception {
		RuntimeException last = null;
		for (int i = 0; i < attempts * 300; i++) {
			try {
				candidate.string().get("recovery-probe", String.class);
				return;
			}
			catch (RuntimeException ex) {
				last = ex;
				Thread.sleep(100);
			}
		}
		throw new AssertionError("client did not recover within " + (attempts * 30) + " seconds", last);
	}

	private static double unknownCount(String command) {
		Counter counter = registry.find(EasyRedisMeters.COMMAND_RESULT_UNKNOWN)
			.tags("instance", INSTANCE, "command", command)
			.counter();
		return (counter != null) ? counter.count() : 0;
	}

	private static double commandCount(String command, String outcome) {
		io.micrometer.core.instrument.Timer timer = registry.find(EasyRedisMeters.COMMAND_DURATION)
			.tags("instance", INSTANCE, "command", command, "outcome", outcome)
			.timer();
		return (timer != null) ? timer.count() : 0;
	}

	private static double gaugeValue(String name) {
		Gauge gauge = registry.find(name).tags("instance", INSTANCE).gauge();
		return (gauge != null) ? gauge.value() : 0;
	}

	private static void awaitClosed(DefaultEasyRedisClient candidate) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
		while (!candidate.isClosed() && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertThat(candidate.isClosed()).isTrue();
	}

	private static void awaitGauge(String name, double expected) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
		while (gaugeValue(name) != expected && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertThat(gaugeValue(name)).isEqualTo(expected);
	}

	private static Set<Long> resourceThreadIds() {
		Set<Long> ids = new HashSet<>();
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			String name = thread.getName();
			if (!name.startsWith("easy-redis-test-")
					&& (name.startsWith("lettuce-") || name.startsWith("easy-redis"))) {
				ids.add(thread.getId());
			}
		}
		return ids;
	}

	private static void awaitNoNewResourceThreads() throws Exception {
		Set<Long> remaining = new HashSet<>(resourceThreadIds());
		remaining.removeAll(baselineThreads);
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (!remaining.isEmpty() && System.nanoTime() < deadline) {
			Thread.sleep(50);
			remaining = new HashSet<>(resourceThreadIds());
			remaining.removeAll(baselineThreads);
		}
		assertThat(remaining).as(threadNames(remaining)).isEmpty();
	}

	private static String threadNames(Set<Long> ids) {
		Set<String> names = new HashSet<>();
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			if (ids.contains(thread.getId())) {
				names.add(thread.getId() + ":" + thread.getName());
			}
		}
		return names.toString();
	}

}

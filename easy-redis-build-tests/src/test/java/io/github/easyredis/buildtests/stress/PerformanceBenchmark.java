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

package io.github.easyredis.buildtests.stress;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.OperatingSystemMXBean;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.easyredis.cache.CacheKeyEncoder;
import io.github.easyredis.cache.CacheLoadResult;
import io.github.easyredis.cache.MultiLevelCache;
import io.github.easyredis.cache.MultiLevelCaches;
import io.github.easyredis.lock.EasyRedisLock;
import io.github.easyredis.lock.EasyRedisLocks;
import io.github.easyredis.lock.LockHandle;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;

/**
 * Reproducible real-Redis latency/allocation/GC matrix; never substitutes for JMH
 * microbenchmarks.
 */
public final class PerformanceBenchmark {

	private PerformanceBenchmark() {
	}

	public static void main(String[] args) throws Exception {
		Duration duration = Duration.parse(System.getProperty("easy.redis.tests.performance.duration", "PT10S"));
		Duration warmup = Duration.parse(System.getProperty("easy.redis.tests.performance.warmup", "PT2S"));
		Path output = Paths.get(System.getProperty("easy.redis.tests.performance.output", "target/performance"));
		Files.createDirectories(output);
		Properties environment = new Properties();
		environment.setProperty("capturedAt", Instant.now().toString());
		environment.setProperty("duration", duration.toString());
		environment.setProperty("warmup", warmup.toString());
		environment.setProperty("java", System.getProperty("java.version"));
		environment.setProperty("vm", System.getProperty("java.vm.name"));
		environment.setProperty("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
		environment.setProperty("processors", Integer.toString(Runtime.getRuntime().availableProcessors()));
		environment.setProperty("maxHeapBytes", Long.toString(Runtime.getRuntime().maxMemory()));
		environment.setProperty("lettuceVersion", packageVersion(RedisClient.class));
		environment.setProperty("nettyVersion", packageVersion(io.netty.buffer.PooledByteBufAllocator.class));
		environment.setProperty("redisImage",
				RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build().getRedisImage());
		store(environment, output.resolve("environment.properties"));
		List<String> summary = new ArrayList<>();
		summary.add(
				"scenario\toperations\tthroughputOpsPerSecond\tp50Ns\tp95Ns\tp99Ns\tp999Ns\tallocatedBytes\tgcCount\tgcTimeMillis");
		for (RedisDeploymentMode mode : Arrays.asList(RedisDeploymentMode.STANDALONE, RedisDeploymentMode.SENTINEL,
				RedisDeploymentMode.CLUSTER)) {
			try (RedisTestEnvironment environmentUnderTest = RedisTestEnvironment.start(mode)) {
				RedisTopology topology = environmentUnderTest.getTopology();
				String prefix = "perf:" + UUID.randomUUID().toString() + ":";
				try (RealStressClient real = RealStressClient.topology(topology, prefix)) {
					if (!real.usesOwnedResources()) {
						throw new IllegalStateException("Performance client must use owned timeout resources");
					}
					if (mode == RedisDeploymentMode.STANDALONE) {
						runStandaloneComparisons(real, topology, prefix, duration, warmup, output, summary);
					}
					else {
						for (int valueBytes : new int[] { 64, 4096 }) {
							String value = value(valueBytes);
							runEasyScenario(real, topology, output, summary, "sync-1", valueBytes, 1, duration, warmup,
									(index) -> real.client().string().set("sync:" + index, value), null);
							runEasyScenario(real, topology, output, summary, "async-8", valueBytes, 8, duration, warmup,
									null, (index) -> real.client().async().string().set("async:" + index, value));
						}
					}
					runEasyScenario(real, topology, output, summary, "pipeline-16", 64, 1, duration, warmup,
							(index) -> real.client().pipeline((commands) -> {
								for (int command = 0; command < 16; command++) {
									commands.set("pipeline:" + index + ":" + command, value(64));
								}
							}), null);
					runEasyScenario(real, topology, output, summary, "zset-8", 64, 1, duration, warmup, (index) -> {
						for (int member = 0; member < 8; member++) {
							real.client().zset().add("zset:" + index, "member:" + member, member);
						}
					}, null);
					if (mode == RedisDeploymentMode.STANDALONE) {
						runComponents(real, topology, output, summary, duration, warmup);
						runObservabilityComparison(topology, prefix, output, summary, duration, warmup);
					}
				}
			}
		}
		Files.write(output.resolve("summary.tsv"), summary);
	}

	private static void runComponents(RealStressClient real, RedisTopology topology, Path output, List<String> summary,
			Duration duration, Duration warmup) throws IOException {
		try (EasyRedisLock manager = EasyRedisLocks.create(real.client())) {
			runEasyScenario(real, topology, output, summary, "lock-acquire-release-1", 64, 1, duration, warmup,
					(index) -> {
						LockHandle handle = manager.tryAcquire("benchmark-lock:" + index, Duration.ofSeconds(1))
							.orElseThrow(() -> new IllegalStateException("benchmark lock was not acquired"));
						handle.close();
					}, null);
		}
		try (MultiLevelCache<String, String> cache = MultiLevelCaches
			.builder(real.client(), "benchmark-cache", (String key) -> CacheLoadResult.of("cached-value"))
			.serializer(real.serializer())
			.keyEncoder(CacheKeyEncoder.stringKeys())
			.valueType(String.class)
			.build()) {
			cache.get("warmup-key");
			runEasyScenario(real, topology, output, summary, "cache-hit-1", 64, 1, duration, warmup, (index) -> {
				if (cache.get("warmup-key").getValue() == null) {
					throw new IllegalStateException("cache hit was not present");
				}
			}, null);
			runEasyScenario(real, topology, output, summary, "cache-loader-1", 64, 1, duration, warmup, (index) -> {
				if (cache.get("miss:" + index).getValue() == null) {
					throw new IllegalStateException("cache loader did not return a value");
				}
			}, null);
		}
	}

	private static void runObservabilityComparison(RedisTopology topology, String prefix, Path output,
			List<String> summary, Duration duration, Duration warmup) throws IOException {
		for (boolean enabled : new boolean[] { false, true }) {
			try (RealStressClient real = RealStressClient.topology(topology, prefix, enabled)) {
				runEasyScenario(real, topology, output, summary, "observability-" + enabled + "-sync-1", 64, 1,
						duration, warmup, (index) -> real.client().string().set("observability:" + index, "value"),
						null);
			}
		}
	}

	private static void runStandaloneComparisons(RealStressClient real, RedisTopology topology, String prefix,
			Duration duration, Duration warmup, Path output, List<String> summary) throws IOException {
		RedisEndpoint endpoint = topology.getSeedEndpoint();
		RedisClient client = RedisClient.create("redis://" + endpoint.getHost() + ":" + endpoint.getPort());
		try (StatefulRedisConnection<byte[], byte[]> connection = client.connect(ByteArrayCodec.INSTANCE)) {
			for (int valueBytes : new int[] { 64, 4096 }) {
				byte[] rawValue = value(valueBytes).getBytes(java.nio.charset.StandardCharsets.UTF_8);
				String easyValue = value(valueBytes);
				runPairedScenario(topology, output, summary, "sync-1", valueBytes, 1, duration, warmup,
						(index) -> connection.sync()
							.set((prefix + "raw:sync:" + index).getBytes(java.nio.charset.StandardCharsets.UTF_8),
									rawValue),
						(index) -> real.client().string().set("sync:" + index, easyValue), null, null);
				runPairedScenario(topology, output, summary, "async-8", valueBytes, 8, duration, warmup, null, null,
						(index) -> connection.async()
							.set((prefix + "raw:async:" + index).getBytes(java.nio.charset.StandardCharsets.UTF_8),
									rawValue),
						(index) -> real.client().async().string().set("async:" + index, easyValue));
			}
		}
		finally {
			client.shutdown();
		}
	}

	private static void runPairedScenario(RedisTopology topology, Path output, List<String> summary, String scenario,
			int valueBytes, int concurrency, Duration duration, Duration warmup, SyncCall rawSync, SyncCall easySync,
			AsyncCall rawAsync, AsyncCall easyAsync) throws IOException {
		List<PairedMeasurement> pairs = new ArrayList<>();
		for (int round = 1; round <= 4; round++) {
			boolean rawFirst = round == 1 || round == 4;
			Measurement raw;
			Measurement easy;
			if (rawFirst) {
				raw = measure(duration, warmup, concurrency, rawSync, rawAsync);
				easy = measure(duration, warmup, concurrency, easySync, easyAsync);
			}
			else {
				easy = measure(duration, warmup, concurrency, easySync, easyAsync);
				raw = measure(duration, warmup, concurrency, rawSync, rawAsync);
			}
			String order = rawFirst ? "raw-easy" : "easy-raw";
			String roundScenario = scenario + "-round-" + round;
			write(topology.getMode().name(), "lettuce-raw", roundScenario, valueBytes, concurrency, raw, output,
					summary);
			write(topology.getMode().name(), "easy-redis", roundScenario, valueBytes, concurrency, easy, output,
					summary);
			pairs.add(new PairedMeasurement(round, order, raw, easy));
		}
		pairs.sort((left, right) -> Double.compare(left.throughputOverhead(), right.throughputOverhead()));
		PairedMeasurement selected = pairs.get(2);
		write(topology.getMode().name(), "lettuce-raw", scenario, valueBytes, concurrency, selected.raw, output,
				summary);
		write(topology.getMode().name(), "easy-redis", scenario, valueBytes, concurrency, selected.easy, output,
				summary);
		Properties audit = new Properties();
		audit.setProperty("selection", "upper-median-throughput-overhead-pair");
		audit.setProperty("selectedRound", Integer.toString(selected.round));
		audit.setProperty("selectedOrder", selected.order);
		for (PairedMeasurement pair : pairs) {
			String key = "round" + pair.round + ".";
			audit.setProperty(key + "order", pair.order);
			audit.setProperty(key + "rawThroughput", Double.toString(pair.raw.throughput()));
			audit.setProperty(key + "easyThroughput", Double.toString(pair.easy.throughput()));
			audit.setProperty(key + "throughputOverheadPct", Double.toString(pair.throughputOverhead()));
			audit.setProperty(key + "rawP50Nanos", Long.toString(pair.raw.latencies.percentile(0.50)));
			audit.setProperty(key + "easyP50Nanos", Long.toString(pair.easy.latencies.percentile(0.50)));
			audit.setProperty(key + "p50OverheadPct", Double.toString(pair.p50Overhead()));
		}
		store(audit, output.resolve("standalone-" + scenario + "-" + valueBytes + "-pair-selection.properties"));
	}

	private static void runEasyScenario(RealStressClient real, RedisTopology topology, Path output,
			List<String> summary, String scenario, int valueBytes, int concurrency, Duration duration, Duration warmup,
			SyncCall sync, AsyncCall async) throws IOException {
		Measurement measurement = measure(duration, warmup, concurrency, sync, async);
		write(topology.getMode().name(), "easy-redis", scenario, valueBytes, concurrency, measurement, output, summary);
	}

	private static Measurement measure(Duration duration, Duration warmup, int concurrency, SyncCall sync,
			AsyncCall async) {
		runPhase(warmup, concurrency, sync, async, null);
		Latencies latencies = new Latencies();
		ResourceSnapshot before = ResourceSnapshot.capture();
		runPhase(duration, concurrency, sync, async, latencies);
		ResourceSnapshot after = ResourceSnapshot.capture();
		return new Measurement(latencies, before, after);
	}

	private static void runPhase(Duration duration, int concurrency, SyncCall sync, AsyncCall async,
			Latencies latencies) {
		long deadline = System.nanoTime() + duration.toNanos();
		AtomicInteger active = new AtomicInteger();
		AtomicReference<Throwable> failure = new AtomicReference<>();
		long index = 0;
		while (System.nanoTime() < deadline || active.get() > 0) {
			if (System.nanoTime() < deadline && active.get() < concurrency) {
				long operation = index++;
				long started = System.nanoTime();
				try {
					if (sync != null) {
						sync.execute(operation);
						if (latencies != null) {
							latencies.add(System.nanoTime() - started);
						}
					}
					else {
						active.incrementAndGet();
						CompletionStage<?> stage = async.execute(operation);
						stage.whenComplete((ignored, error) -> {
							if (error != null) {
								failure.compareAndSet(null, error);
							}
							if (latencies != null) {
								latencies.add(System.nanoTime() - started);
							}
							active.decrementAndGet();
						});
					}
				}
				catch (Throwable ex) {
					failure.compareAndSet(null, ex);
					if (async != null) {
						active.decrementAndGet();
					}
				}
			}
			if (failure.get() != null) {
				throw new IllegalStateException("Performance operation failed", failure.get());
			}
			if (active.get() >= concurrency) {
				Thread.yield();
			}
		}
		if (failure.get() != null) {
			throw new IllegalStateException("Performance operation failed", failure.get());
		}
	}

	private static void write(String mode, String client, String scenario, int valueBytes, int concurrency,
			Measurement measurement, Path output, List<String> summary) throws IOException {
		Latencies latencies = measurement.latencies;
		latencies.sort();
		Properties report = new Properties();
		report.setProperty("mode", mode);
		report.setProperty("client", client);
		report.setProperty("scenario", scenario);
		report.setProperty("valueBytes", Integer.toString(valueBytes));
		report.setProperty("concurrency", Integer.toString(concurrency));
		report.setProperty("operations", Long.toString(latencies.size));
		report.setProperty("elapsedNanos", Long.toString(measurement.after.nanoTime - measurement.before.nanoTime));
		report.setProperty("throughputOpsPerSecond", Double.toString(measurement.throughput()));
		report.setProperty("p50Nanos", Long.toString(latencies.percentile(0.50)));
		report.setProperty("p95Nanos", Long.toString(latencies.percentile(0.95)));
		report.setProperty("p99Nanos", Long.toString(latencies.percentile(0.99)));
		report.setProperty("p999Nanos", Long.toString(latencies.percentile(0.999)));
		report.setProperty("meanNanos", Double.toString(latencies.mean()));
		report.setProperty("meanCi95Nanos", Double.toString(latencies.meanCi95()));
		report.setProperty("allocatedBytes",
				Long.toString(measurement.after.allocatedBytes - measurement.before.allocatedBytes));
		report.setProperty("gcCount", Long.toString(measurement.after.gcCount - measurement.before.gcCount));
		report.setProperty("gcTimeMillis",
				Long.toString(measurement.after.gcTimeMillis - measurement.before.gcTimeMillis));
		report.setProperty("heapUsedBytes", Long.toString(measurement.after.heapUsedBytes));
		report.setProperty("nonHeapUsedBytes", Long.toString(measurement.after.nonHeapUsedBytes));
		report.setProperty("processRssBytes", Long.toString(measurement.after.processRssBytes));
		store(report,
				output.resolve(mode.toLowerCase() + "-" + client + "-" + scenario + "-" + valueBytes + ".properties"));
		summary.add(mode + "-" + client + "-" + scenario + "-" + valueBytes + "\t" + latencies.size + "\t"
				+ report.getProperty("throughputOpsPerSecond") + "\t" + report.getProperty("p50Nanos") + "\t"
				+ report.getProperty("p95Nanos") + "\t" + report.getProperty("p99Nanos") + "\t"
				+ report.getProperty("p999Nanos") + "\t" + report.getProperty("allocatedBytes") + "\t"
				+ report.getProperty("gcCount") + "\t" + report.getProperty("gcTimeMillis"));
		System.out.println("PERF " + summary.get(summary.size() - 1));
	}

	private static String packageVersion(Class<?> type) {
		String version = type.getPackage().getImplementationVersion();
		return (version != null) ? version : "unknown";
	}

	static String value(int bytes) {
		char[] chars = new char[bytes];
		Arrays.fill(chars, 'v');
		return new String(chars);
	}

	private static void store(Properties properties, Path path) throws IOException {
		try (OutputStream stream = Files.newOutputStream(path)) {
			properties.store(stream, "easy-redis real performance measurement");
		}
	}

	@FunctionalInterface
	private interface SyncCall {

		void execute(long index);

	}

	@FunctionalInterface
	private interface AsyncCall {

		CompletionStage<?> execute(long index);

	}

	private static final class Latencies {

		// 4M samples cost 32MB; beyond that the fixed-heap run must downsample instead of
		// growing
		// until the JVM dies. Periodic thinning keeps percentile estimates unbiased.
		private static final int MAX_SAMPLES = 1 << 22;

		private long[] values = new long[4096];

		private int size;

		private int stride = 1;

		private long seen;

		private synchronized void add(long value) {
			if (this.seen++ % this.stride != 0) {
				return;
			}
			if (this.size == this.values.length) {
				if (this.values.length >= MAX_SAMPLES) {
					int kept = 0;
					for (int i = 0; i < this.size; i += 2) {
						this.values[kept++] = this.values[i];
					}
					this.size = kept;
					this.stride *= 2;
				}
				else {
					this.values = Arrays.copyOf(this.values, Math.min(this.values.length * 2, MAX_SAMPLES));
				}
			}
			this.values[this.size++] = value;
		}

		private void sort() {
			Arrays.sort(this.values, 0, this.size);
			if (this.size == 0) {
				throw new IllegalStateException("No measured operations");
			}
		}

		private long percentile(double percentile) {
			return this.values[Math.min(this.size - 1, (int) Math.ceil(this.size * percentile) - 1)];
		}

		private double mean() {
			double sum = 0;
			for (int i = 0; i < this.size; i++) {
				sum += this.values[i];
			}
			return sum / this.size;
		}

		private double meanCi95() {
			double mean = mean();
			double squares = 0;
			for (int i = 0; i < this.size; i++) {
				double delta = this.values[i] - mean;
				squares += delta * delta;
			}
			return 1.96 * Math.sqrt(squares / this.size) / Math.sqrt(this.size);
		}

	}

	private static final class PairedMeasurement {

		private final int round;

		private final String order;

		private final Measurement raw;

		private final Measurement easy;

		private PairedMeasurement(int round, String order, Measurement raw, Measurement easy) {
			this.round = round;
			this.order = order;
			this.raw = raw;
			this.easy = easy;
		}

		private double throughputOverhead() {
			return (this.raw.throughput() - this.easy.throughput()) * 100 / this.raw.throughput();
		}

		private double p50Overhead() {
			return (this.easy.latencies.percentile(0.50) - this.raw.latencies.percentile(0.50)) * 100.0
					/ this.raw.latencies.percentile(0.50);
		}

	}

	private static final class Measurement {

		private final Latencies latencies;

		private final ResourceSnapshot before;

		private final ResourceSnapshot after;

		private Measurement(Latencies latencies, ResourceSnapshot before, ResourceSnapshot after) {
			this.latencies = latencies;
			this.before = before;
			this.after = after;
		}

		private double throughput() {
			return this.latencies.size * 1_000_000_000.0 / (this.after.nanoTime - this.before.nanoTime);
		}

	}

	private static final class ResourceSnapshot {

		private final long nanoTime = System.nanoTime();

		private final long allocatedBytes;

		private final long gcCount;

		private final long gcTimeMillis;

		private final long heapUsedBytes;

		private final long nonHeapUsedBytes;

		private final long processRssBytes;

		private ResourceSnapshot() {
			this.allocatedBytes = ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean())
				.getThreadAllocatedBytes(Thread.currentThread().getId());
			long count = 0;
			long time = 0;
			for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
				count += Math.max(0, collector.getCollectionCount());
				time += Math.max(0, collector.getCollectionTime());
			}
			this.gcCount = count;
			this.gcTimeMillis = time;
			MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
			this.heapUsedBytes = memory.getHeapMemoryUsage().getUsed();
			this.nonHeapUsedBytes = memory.getNonHeapMemoryUsage().getUsed();
			this.processRssBytes = processRss();
		}

		private static ResourceSnapshot capture() {
			return new ResourceSnapshot();
		}

		private static long processRss() {
			try {
				OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
				Method method = os.getClass().getMethod("getProcessMemoryUsed");
				method.setAccessible(true);
				return (Long) method.invoke(os);
			}
			catch (ReflectiveOperationException | RuntimeException ex) {
				return -1;
			}
		}

	}

}

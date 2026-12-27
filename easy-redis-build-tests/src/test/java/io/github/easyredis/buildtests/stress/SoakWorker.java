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
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Optional;
import java.util.Properties;

import io.github.easyredis.cache.CacheKeyEncoder;
import io.github.easyredis.core.admin.ScanRequest;
import io.github.easyredis.cache.CacheLoadResult;
import io.github.easyredis.cache.CacheSettings;
import io.github.easyredis.cache.MultiLevelCache;
import io.github.easyredis.cache.MultiLevelCaches;
import io.github.easyredis.idempotency.IdempotencyClaim;
import io.github.easyredis.idempotency.IdempotencyCompletion;
import io.github.easyredis.idempotency.IdempotencyFingerprint;
import io.github.easyredis.idempotency.IdempotencyRequest;
import io.github.easyredis.idempotency.IdempotencyResult;
import io.github.easyredis.idempotency.IdempotencyStore;
import io.github.easyredis.idempotency.IdempotencyStores;
import io.github.easyredis.lock.EasyRedisLock;
import io.github.easyredis.lock.EasyRedisLocks;
import io.github.easyredis.lock.LockHandle;
import io.github.easyredis.monitor.ClientMetricsMonitor;
import io.github.easyredis.monitor.ClientMetricsSettings;
import io.github.easyredis.monitor.MicrometerClientMetricsSource;
import io.github.easyredis.core.scan.ScanSession;

/** One continuously running OS process. A short duration is only a smoke test. */
public final class SoakWorker {

	private SoakWorker() {
	}

	public static void main(String[] args) throws Exception {
		if (args.length != 7) {
			throw new IllegalArgumentException("Expected kind host port worker durationMillis report faultWindow");
		}
		String kind = args[0];
		int worker = Integer.parseInt(args[3]);
		long durationMillis = Long.parseLong(args[4]);
		Path report = Paths.get(args[5]);
		Path faultWindow = Paths.get(args[6]);
		Properties state = new Properties();
		long started = System.nanoTime();
		long attempts = 0;
		long operations = 0;
		long faultErrors = 0;
		long faults = 0;
		try (RealStressClient resources = new RealStressClient("soak-" + kind + "-" + worker, args[1],
				Integer.parseInt(args[2])); Operation operation = operation(kind, resources)) {
			long deadline = started + Duration.ofMillis(durationMillis).toNanos();
			long lastReport = 0;
			while (System.nanoTime() < deadline) {
				try {
					operation.run(++attempts);
					operations++;
				}
				catch (RuntimeException ex) {
					if (!inFaultWindow(faultWindow) && !recoverableFault(ex)) {
						throw ex;
					}
					faultErrors++;
					faults = attempts;
					state.setProperty("lastFaultError", ex.toString());
					Thread.sleep(50);
				}
				if ((attempts % 20) == 0) {
					Thread.sleep(5);
				}
				long now = System.nanoTime();
				if (now - lastReport >= Duration.ofSeconds(10).toNanos()) {
					writeReport(report, state, "RUNNING", kind, worker, started, attempts, operations, faultErrors,
							faults, null);
					lastReport = now;
				}
			}
		}
		catch (Throwable ex) {
			writeReport(report, state, "FAIL", kind, worker, started, attempts, operations, faultErrors, attempts,
					ex.toString());
			throw ex;
		}
		awaitThreadQuiescence();
		writeReport(report, state, "PASS", kind, worker, started, attempts, operations, faultErrors, faults, null);
	}

	/**
	 * Executor and subscription shutdown is asynchronous; report PASS only once the
	 * thread count has stopped shrinking so the leak gates compare settled numbers.
	 */
	private static void awaitThreadQuiescence() throws InterruptedException {
		int stable = 0;
		int previous = Integer.MAX_VALUE;
		long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
		while (System.nanoTime() < deadline && stable < 3) {
			int live = Thread.getAllStackTraces().size();
			if (lettuceThreadCount() == 0 && live >= previous) {
				stable++;
			}
			else {
				stable = 0;
			}
			previous = live;
			if (stable < 3) {
				Thread.sleep(300);
			}
		}
	}

	static int lettuceThreadCount() {
		return (int) Thread.getAllStackTraces()
			.keySet()
			.stream()
			.filter(thread -> thread.getName().startsWith("lettuce-"))
			.count();
	}

	private static boolean recoverableFault(Throwable ex) {
		for (Throwable current = ex; current != null; current = current.getCause()) {
			if (current instanceof io.github.easyredis.core.exception.ResultUnknownException
					|| current instanceof io.github.easyredis.core.exception.ScanCursorInvalidatedException
					|| current instanceof io.github.easyredis.lock.EasyRedisLockException
					|| current instanceof io.github.easyredis.cache.EasyRedisCacheException) {
				return true;
			}
		}
		return false;
	}

	private static boolean inFaultWindow(Path faultWindow) {
		try {
			return Files.exists(faultWindow) && Long
				.parseLong(new String(Files.readAllBytes(faultWindow), StandardCharsets.UTF_8).trim()) >= System
					.currentTimeMillis();
		}
		catch (IOException | NumberFormatException ex) {
			return false;
		}
	}

	private static Operation operation(String kind, RealStressClient resources) {
		if ("lock".equals(kind)) {
			return new LockOperation(resources);
		}
		if ("idempotency".equals(kind)) {
			return new IdempotencyOperation(resources);
		}
		if ("cache".equals(kind)) {
			return new CacheOperation(resources);
		}
		if ("core".equals(kind)) {
			return new CoreOperation(resources);
		}
		throw new IllegalArgumentException("Unknown soak kind " + kind);
	}

	private static void writeReport(Path report, Properties state, String status, String kind, int worker, long started,
			long attempts, long operations, long faultErrors, long lastFaultAttempt, String error) throws IOException {
		Files.createDirectories(report.getParent());
		MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
		state.setProperty("status", status);
		state.setProperty("kind", kind);
		state.setProperty("worker", Integer.toString(worker));
		state.setProperty("elapsedMillis", Long.toString(Duration.ofNanos(System.nanoTime() - started).toMillis()));
		state.setProperty("operations", Long.toString(operations));
		state.setProperty("attempts", Long.toString(attempts));
		state.setProperty("faultErrors", Long.toString(faultErrors));
		state.setProperty("lastFaultAttempt", Long.toString(lastFaultAttempt));
		state.setProperty("heapUsedBytes", Long.toString(memory.getHeapMemoryUsage().getUsed()));
		state.setProperty("heapCommittedBytes", Long.toString(memory.getHeapMemoryUsage().getCommitted()));
		state.setProperty("nonHeapUsedBytes", Long.toString(memory.getNonHeapMemoryUsage().getUsed()));
		state.setProperty("liveThreads", Integer.toString(Thread.getAllStackTraces().size()));
		state.setProperty("lettuceThreads", Integer.toString(lettuceThreadCount()));
		if (error != null) {
			state.setProperty("error", error);
		}
		else {
			state.remove("error");
		}
		Path temporary = report.resolveSibling(report.getFileName() + ".tmp");
		try (OutputStream output = Files.newOutputStream(temporary)) {
			state.store(output, "easy-redis soak worker");
		}
		try {
			Files.move(temporary, report, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (IOException ex) {
			Files.move(temporary, report, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	static Properties readReport(Path report) throws IOException {
		Properties properties = new Properties();
		try (InputStream input = Files.newInputStream(report)) {
			properties.load(input);
		}
		return properties;
	}

	private interface Operation extends AutoCloseable {

		void run(long sequence) throws Exception;

		@Override
		void close();

	}

	private static final class LockOperation implements Operation {

		private final RealStressClient resources;

		private final EasyRedisLock lock;

		private LockOperation(RealStressClient resources) {
			this.resources = resources;
			this.lock = EasyRedisLocks.create(resources.client());
		}

		@Override
		public void run(long sequence) throws Exception {
			try (LockHandle ignored = this.lock.tryAcquire("soak-lock", Duration.ofSeconds(10))
				.orElseThrow(() -> new IllegalStateException("Soak lock wait timed out"))) {
				String previous = this.resources.client().string().get("soak-lock-counter", String.class);
				int next = (previous != null ? Integer.parseInt(previous) : 0) + 1;
				this.resources.client().string().set("soak-lock-counter", Integer.toString(next));
			}
		}

		@Override
		public void close() {
			this.lock.close();
		}

	}

	private static final class IdempotencyOperation implements Operation {

		private final RealStressClient resources;

		private final IdempotencyStore store;

		private final int worker;

		private IdempotencyOperation(RealStressClient resources) {
			this.resources = resources;
			this.store = IdempotencyStores.create(resources.client());
			this.worker = Integer.parseInt(ManagementFactory.getRuntimeMXBean().getName().split("@")[0]) & 0xff;
		}

		@Override
		public void run(long sequence) {
			String key = "soak-request-" + this.worker + "-" + sequence;
			IdempotencyRequest request = IdempotencyRequest.newRequest(key,
					IdempotencyFingerprint.of("0000000000000000000000000000000000000000000000000000000000000000"),
					Duration.ofSeconds(30), Duration.ofSeconds(60));
			IdempotencyClaim claim = this.store.acquire(request);
			if (!claim.isAcquired()) {
				throw new IllegalStateException("New soak idempotency request was not acquired: " + key);
			}
			this.resources.client().string().increment("soak-idempotency-counter");
			this.store.complete(IdempotencyCompletion.withResult(request, "done".getBytes(StandardCharsets.UTF_8),
					"utf8-stress", Duration.ofSeconds(60)));
			if (this.store.acquire(request).isAcquired()) {
				throw new IllegalStateException("Completed soak request was acquired twice: " + key);
			}
			Optional<IdempotencyResult> replay = this.store.findResult(key);
			if (!replay.isPresent()) {
				throw new IllegalStateException("Completed soak result was not replayable: " + key);
			}
		}

		@Override
		public void close() {
			this.store.close();
		}

	}

	private static final class CacheOperation implements Operation {

		private final MultiLevelCache<String, String> cache;

		private CacheOperation(RealStressClient resources) {
			CacheSettings settings = CacheSettings.builder()
				.remoteTtl(Duration.ofSeconds(60))
				.localTtl(Duration.ofSeconds(5))
				.localRefreshAfter(Duration.ofSeconds(4))
				.ttlJitter(Duration.ZERO)
				.staleWindow(Duration.ZERO)
				.build();
			this.cache = MultiLevelCaches.<String, String>builder(resources.client(), "soak-cache", key -> {
				resources.client().string().increment("soak-cache-loads");
				return CacheLoadResult.of("value-" + key);
			})
				.serializer(resources.serializer())
				.keyEncoder(CacheKeyEncoder.stringKeys())
				.valueType(String.class)
				.settings(settings)
				.build();
		}

		@Override
		public void run(long sequence) {
			String key = "soak-key-" + (sequence % 100);
			String value = this.cache.get(key).getValue();
			if (!("value-" + key).equals(value)) {
				throw new IllegalStateException("Unexpected soak cache value: " + value);
			}
		}

		@Override
		public void close() {
			this.cache.close();
		}

	}

	private static final class CoreOperation implements Operation {

		private final RealStressClient resources;

		private final ClientMetricsMonitor monitor;

		private CoreOperation(RealStressClient resources) {
			this.resources = resources;
			this.resources.client().string().set("soak-scan-key", "value");
			this.monitor = ClientMetricsMonitor.create(ClientMetricsSettings.builder().build());
			this.monitor.register(new MicrometerClientMetricsSource(resources.meterRegistry(), "soak-core",
					resources.client().hotKeys()));
			this.monitor.start();
		}

		@Override
		public void run(long sequence) {
			try (ScanSession session = this.resources.client()
				.scan()
				.scan(ScanRequest.builder().match("soak-scan-*").count(20).maxBatches(2).build())) {
				while (session.hasNext()) {
					session.next();
				}
			}
			if (this.resources.client().scan().activeSessions() != 0) {
				throw new IllegalStateException("SCAN session was not closed");
			}
			if (sequence > 100 && (sequence % 20) == 0 && this.monitor.snapshot("soak-core") == null) {
				throw new IllegalStateException("Client metrics monitor produced no snapshot");
			}
		}

		@Override
		public void close() {
			this.monitor.close();
		}

	}

}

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

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisProbes;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in long-running verification. The default duration is exactly 24 hours. */
@EnabledIfSystemProperty(named = "easy.redis.tests.soak", matches = "true")
class SoakIT {

	private static final String[] KINDS = { "lock", "idempotency", "cache", "core" };

	private static RedisTestEnvironment environment;

	private static RedisEndpoint endpoint;

	private static RedisEndpoint directEndpoint;

	@BeforeAll
	static void startRedis() {
		environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).toxiproxyEnabled(true).build());
		endpoint = environment.getTopology().getMaster().getClientEndpoint();
		directEndpoint = environment.getTopology().getMaster().getDirectEndpoint();
	}

	@AfterAll
	static void closeRedis() {
		if (environment != null) {
			environment.close();
		}
	}

	@Test
	void independentProcessesRemainHealthyForTheRequestedDuration() throws Exception {
		Duration duration = Duration.parse(System.getProperty("easy.redis.tests.soak-duration", "PT24H"));
		assertThat(duration).isPositive();
		Path output = Paths.get(System.getProperty("easy.redis.tests.soak-output", "target/soak"));
		Files.createDirectories(output);
		Path faultWindow = output.resolve("fault-window.txt");
		Files.deleteIfExists(faultWindow);
		List<Process> processes = new ArrayList<>();
		Map<String, Path> reports = new LinkedHashMap<>();
		Map<String, Long> previousOperations = new LinkedHashMap<>();
		Map<String, Long> lastProgress = new LinkedHashMap<>();
		Map<String, Properties> initialReports = new LinkedHashMap<>();
		List<WorkerSample> samples = new ArrayList<>();
		RedisClient redis = RedisClient
			.create("redis://" + directEndpoint.getHost() + ":" + directEndpoint.getPort());
		long started = System.nanoTime();
		try (StatefulRedisConnection<String, String> connection = redis.connect();
				BufferedWriter csv = Files.newBufferedWriter(output.resolve("samples.csv"), StandardCharsets.UTF_8)) {
			csv.write("elapsedMillis,kind,operations,heapUsedBytes,heapCommittedBytes,liveThreads,lettuceThreads,"
					+ "connectedClients\n");
			for (int worker = 0; worker < KINDS.length; worker++) {
				String kind = KINDS[worker];
				Path report = output.resolve(kind + ".properties");
				reports.put(kind, report);
				Files.deleteIfExists(report);
				Process process = process(kind, worker, duration, output, report).start();
				processes.add(process);
				previousOperations.put(kind, -1L);
				lastProgress.put(kind, started);
			}
			long deadline = started + duration.toNanos() + Duration.ofMinutes(3).toNanos();
			long lastSample = 0;
			long faultInterval = duration.compareTo(Duration.ofMinutes(5)) < 0 ? Duration.ofSeconds(20).toNanos()
					: Duration.ofMinutes(5).toNanos();
			long lastFault = started;
			int reconnects = 0;
			int connectedClients = -1;
			int initialConnectedClients = -1;
			while (System.nanoTime() < deadline && anyAlive(processes)) {
				long now = System.nanoTime();
				if (now - lastFault >= faultInterval) {
					Files.write(faultWindow,
							Long.toString(System.currentTimeMillis() + 30000).getBytes(StandardCharsets.UTF_8));
					bounceMasterProxy();
					lastFault = now;
					reconnects++;
				}
				if (now - lastSample >= Duration.ofSeconds(30).toNanos()) {
					connectedClients = sample(output, csv, reports, samples, started, connection);
					if (initialConnectedClients < 0) {
						initialConnectedClients = connectedClients;
					}
					lastSample = now;
				}
				for (int i = 0; i < processes.size(); i++) {
					Process process = processes.get(i);
					String kind = KINDS[i];
					if (!process.isAlive() && process.exitValue() != 0) {
						throw new AssertionError(kind + " soak worker failed: " + read(output.resolve(kind + ".log")));
					}
					Path report = reports.get(kind);
					if (Files.exists(report)) {
						Properties current = SoakWorker.readReport(report);
						if (Long.parseLong(current.getProperty("elapsedMillis")) >= 10_000) {
							initialReports.putIfAbsent(kind, current);
						}
						long operations = Long.parseLong(current.getProperty("operations"));
						if (operations > previousOperations.get(kind)) {
							previousOperations.put(kind, operations);
							lastProgress.put(kind, now);
						}
						else if ("RUNNING".equals(current.getProperty("status"))
								&& now - lastProgress.get(kind) > Duration.ofMinutes(2).toNanos()) {
							dumpThreads(process, output, kind);
							throw new AssertionError(kind + " made no successful progress for two minutes; attempts="
									+ current.getProperty("attempts") + ", faultErrors=" + current.getProperty("faultErrors")
									+ ", lastFaultError=" + current.getProperty("lastFaultError") + ", threadDump="
									+ output.resolve(kind + "-threaddump.txt").toAbsolutePath());
						}
					}
				}
				Thread.sleep(1000);
			}
			for (int i = 0; i < processes.size(); i++) {
				Process process = processes.get(i);
				if (!process.waitFor(10, TimeUnit.SECONDS)) {
					process.destroyForcibly();
					throw new AssertionError(KINDS[i] + " exceeded the requested duration");
				}
				Path failureLog = output.resolve(KINDS[i] + ".log");
				assertThat(process.exitValue()).as(() -> read(failureLog)).isZero();
			}
			connectedClients = sample(output, csv, reports, samples, started, connection);
			Properties summary = verifyReports(duration, reports, initialReports, samples, initialConnectedClients,
					connectedClients, reconnects);
			Path summaryPath = output.resolve("summary.properties");
			try (java.io.OutputStream file = Files.newOutputStream(summaryPath)) {
				summary.store(file, "easy-redis real multi-process soak");
			}
			System.out.println("SOAK PASS profile=" + summary.getProperty("profile") + " actualMillis="
					+ summary.getProperty("actualMillis") + " summary=" + summaryPath.toAbsolutePath());
		}
		finally {
			for (Process process : processes) {
				if (process.isAlive()) {
					process.destroyForcibly();
				}
			}
			redis.shutdown();
		}
	}

	private static Properties verifyReports(Duration requested, Map<String, Path> reports,
			Map<String, Properties> initialReports, List<WorkerSample> samples, int initialConnectedClients,
			int connectedClients, int reconnects) {
		assertThat(reconnects).isPositive();
		assertThat(initialConnectedClients).isPositive();
		assertThat(connectedClients).isLessThanOrEqualTo(initialConnectedClients + 2);
		Properties summary = new Properties();
		long actualMillis = 0;
		long totalFaultErrors = 0;
		for (String kind : KINDS) {
			Properties report = readReport(reports.get(kind));
			assertThat(report.getProperty("status")).isEqualTo("PASS");
			assertThat(Long.parseLong(report.getProperty("operations"))).isPositive();
			assertThat(Long.parseLong(report.getProperty("elapsedMillis")))
				.isGreaterThanOrEqualTo(requested.toMillis());
			assertThat(report.getProperty("lettuceThreads")).isEqualTo("0");
			long faultErrors = Long.parseLong(report.getProperty("faultErrors"));
			totalFaultErrors += faultErrors;
			assertThat(faultErrors == 0 || Long.parseLong(report.getProperty("lastFaultAttempt")) > 0)
				.as("a faulted worker must record the attempt of its last fault")
				.isTrue();
			Properties initial = initialReports.get(kind);
			assertThat(initial).isNotNull();
			assertThat(Long.parseLong(report.getProperty("liveThreads")))
				.isLessThanOrEqualTo(Long.parseLong(initial.getProperty("liveThreads")) + 2);
			assertThat(Long.parseLong(report.getProperty("heapCommittedBytes"))).isLessThanOrEqualTo(
					Math.max(512L * 1024 * 1024, Long.parseLong(initial.getProperty("heapCommittedBytes")) * 4));
			actualMillis = Math.max(actualMillis, Long.parseLong(report.getProperty("elapsedMillis")));
			for (String key : report.stringPropertyNames()) {
				if (!"status".equals(key)) {
					summary.setProperty(kind + "." + key, report.getProperty(key));
				}
			}
		}
		assertThat(samples).isNotEmpty();
		if (requested.compareTo(Duration.ofHours(1)) >= 0) {
			assertThat(totalFaultErrors)
				.as("a long soak must prove injected faults actually reached the workers")
				.isPositive();
		}
		summary.setProperty("status", "PASS");
		summary.setProperty("profile", requested.equals(Duration.ofHours(24)) ? "24h" : "smoke");
		summary.setProperty("requestedDuration", requested.toString());
		summary.setProperty("requestedMillis", Long.toString(requested.toMillis()));
		summary.setProperty("actualMillis", Long.toString(actualMillis));
		summary.setProperty("samples", Integer.toString(samples.size()));
		summary.setProperty("faultReconnects", Integer.toString(reconnects));
		summary.setProperty("connectedClients.initial", Integer.toString(initialConnectedClients));
		summary.setProperty("connectedClients.final", Integer.toString(connectedClients));
		return summary;
	}

	private static int sample(Path output, BufferedWriter csv, Map<String, Path> reports, List<WorkerSample> samples,
			long started, StatefulRedisConnection<String, String> connection) throws IOException {
		String info = connection.sync().info("clients");
		int clients = parseConnectedClients(info);
		long elapsed = Duration.ofNanos(System.nanoTime() - started).toMillis();
		for (String kind : KINDS) {
			Path path = reports.get(kind);
			if (!Files.exists(path)) {
				continue;
			}
			Properties report = SoakWorker.readReport(path);
			WorkerSample sample = new WorkerSample(elapsed, kind, Long.parseLong(report.getProperty("operations")),
					Long.parseLong(report.getProperty("heapUsedBytes")),
					Long.parseLong(report.getProperty("heapCommittedBytes")),
					Long.parseLong(report.getProperty("liveThreads")), clients);
			samples.add(sample);
			csv.write(sample.elapsedMillis + "," + kind + "," + sample.operations + "," + sample.heapUsedBytes + ","
					+ sample.heapCommittedBytes + "," + sample.liveThreads + "," + report.getProperty("lettuceThreads")
					+ "," + clients + "\n");
		}
		csv.flush();
		return clients;
	}

	private static int parseConnectedClients(String info) {
		for (String line : info.split("\\R")) {
			if (line.startsWith("connected_clients:")) {
				return Integer.parseInt(line.substring("connected_clients:".length()).trim());
			}
		}
		throw new IllegalArgumentException("INFO clients did not contain connected_clients: " + info);
	}

	private static ProcessBuilder process(String kind, int worker, Duration duration, Path output, Path report) {
		String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
		String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
		return new ProcessBuilder(java, "-Xrs", "-cp", classPath, SoakWorker.class.getName(), kind,
				endpoint.getHost(), Integer.toString(endpoint.getPort()), Integer.toString(worker),
				Long.toString(duration.toMillis()), report.toAbsolutePath().toString(),
				output.resolve("fault-window.txt").toAbsolutePath().toString())
			.redirectErrorStream(true)
			.redirectOutput(output.resolve(kind + ".log").toFile());
	}

	/**
	 * Capture the stalled worker's thread dump before teardown destroys the evidence.
	 * Best-effort: diagnostics must never mask the original failure.
	 */
	private static void dumpThreads(Process process, Path output, String kind) {
		try {
			Path dump = output.resolve(kind + "-threaddump.txt");
			String jcmd = System.getProperty("java.home") + File.separator + "bin" + File.separator + "jcmd";
			// the module compiles at the Java 8 baseline but always runs on JDK 17+
			long pid = (Long) Process.class.getMethod("pid").invoke(process);
			Process capture = new ProcessBuilder(jcmd, Long.toString(pid), "Thread.print")
				.redirectErrorStream(true)
				.redirectOutput(dump.toFile())
				.start();
			if (!capture.waitFor(30, TimeUnit.SECONDS)) {
				capture.destroyForcibly();
			}
		}
		catch (IOException | InterruptedException | ReflectiveOperationException ex) {
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			System.err.println("thread dump capture failed for " + kind + ": " + ex);
		}
	}

	/**
	 * Really drop and restore client connectivity. The probe assertions make every
	 * fault window provably real instead of trusting an enable-only proxy call.
	 */
	private static void bounceMasterProxy() throws InterruptedException {
		String masterId = environment.getTopology().getMaster().getId();
		Duration probeTimeout = environment.getConfig().getProbeTimeout();
		environment.faults().disconnect(masterId);
		assertThat(RedisProbes.ping(endpoint, probeTimeout).isSuccessful())
			.as("fault injection must drop client connectivity")
			.isFalse();
		Thread.sleep(500);
		environment.faults().reconnect(masterId);
		long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (System.nanoTime() < deadline) {
			if (RedisProbes.ping(endpoint, probeTimeout).isSuccessful()) {
				return;
			}
			Thread.sleep(200);
		}
		throw new AssertionError("client connectivity did not recover after a proxy bounce");
	}

	private static boolean anyAlive(List<Process> processes) {
		for (Process process : processes) {
			if (process.isAlive()) {
				return true;
			}
		}
		return false;
	}

	private static Properties readReport(Path path) {
		try {
			return SoakWorker.readReport(path);
		}
		catch (IOException ex) {
			throw new IllegalStateException("Unable to read " + path, ex);
		}
	}

	private static String read(Path path) {
		try {
			return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			return "Unable to read " + path + ": " + ex;
		}
	}

	private static final class WorkerSample {

		private final long elapsedMillis;

		private final String kind;

		private final long operations;

		private final long heapUsedBytes;

		private final long heapCommittedBytes;

		private final long liveThreads;

		private final int connectedClients;

		private WorkerSample(long elapsedMillis, String kind, long operations, long heapUsedBytes,
				long heapCommittedBytes, long liveThreads, int connectedClients) {
			this.elapsedMillis = elapsedMillis;
			this.kind = kind;
			this.operations = operations;
			this.heapUsedBytes = heapUsedBytes;
			this.heapCommittedBytes = heapCommittedBytes;
			this.liveThreads = liveThreads;
			this.connectedClients = connectedClients;
		}

	}

}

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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Four independent JVMs per component, all sharing one real Redis deployment. */
@Tag("redis-contract")
class MultiProcessStressIT {

	private static final int WORKERS = 4;

	private static RedisTestEnvironment environment;

	private static RedisEndpoint endpoint;

	@BeforeAll
	static void startRedis() {
		environment = RedisTestEnvironment.start(RedisDeploymentMode.STANDALONE);
		endpoint = environment.getTopology().getMaster().getClientEndpoint();
	}

	@AfterAll
	static void closeRedis() {
		if (environment != null) {
			environment.close();
		}
	}

	@Test
	void independentProcessesCannotInterleaveLockCriticalSections() throws Exception {
		List<Properties> reports = runWorkers("lock");
		assertThat(reports).hasSize(WORKERS);
		for (Properties report : reports) {
			assertThat(report.getProperty("operations")).isEqualTo("30");
		}
		try (RealStressClient verifier = new RealStressClient("stress-lock-verifier", endpoint.getHost(),
				endpoint.getPort())) {
			assertThat(verifier.client().string().get("lock-counter", String.class)).isEqualTo("120");
		}
	}

	@Test
	void independentProcessesExecuteEachIdempotentRequestOnce() throws Exception {
		List<Properties> reports = runWorkers("idempotency");
		int claims = 0;
		for (Properties report : reports) {
			claims += Integer.parseInt(report.getProperty("claims"));
			assertThat(report.getProperty("operations")).isEqualTo("50");
		}
		assertThat(claims).isEqualTo(50);
		try (RealStressClient verifier = new RealStressClient("stress-idempotency-verifier", endpoint.getHost(),
				endpoint.getPort())) {
			assertThat(verifier.client().string().get("idempotency-counter", String.class)).isEqualTo("50");
		}
	}

	@Test
	void independentProcessesPreserveCacheValuesUnderConcurrentLoads() throws Exception {
		List<Properties> reports = runWorkers("cache");
		for (Properties report : reports) {
			assertThat(report.getProperty("operations")).isEqualTo("50");
		}
		try (RealStressClient verifier = new RealStressClient("stress-cache-verifier", endpoint.getHost(),
				endpoint.getPort())) {
			long loads = Long.parseLong(verifier.client().string().get("cache-loader-counter", String.class));
			assertThat(loads).as("single-flight is per JVM; every process may load a cold key")
				.isBetween(50L, (long) WORKERS * 50);
		}
	}

	private static List<Properties> runWorkers(String kind) throws Exception {
		Path output = Paths.get("target", "multiprocess", kind);
		Files.createDirectories(output);
		List<Process> processes = new ArrayList<>();
		List<Path> reports = new ArrayList<>();
		List<Path> logs = new ArrayList<>();
		for (int worker = 0; worker < WORKERS; worker++) {
			Path report = output.resolve("worker-" + worker + ".properties");
			Path log = output.resolve("worker-" + worker + ".log");
			Files.deleteIfExists(report);
			Files.deleteIfExists(log);
			Process process = process(kind, worker, report, log).start();
			processes.add(process);
			reports.add(report);
			logs.add(log);
		}
		List<Properties> results = new ArrayList<>();
		for (int worker = 0; worker < WORKERS; worker++) {
			Process process = processes.get(worker);
			if (!process.waitFor(120, TimeUnit.SECONDS)) {
				process.destroyForcibly();
				throw new AssertionError(kind + " worker " + worker + " timed out: " + read(logs.get(worker)));
			}
			Path workerLog = logs.get(worker);
			assertThat(process.exitValue()).as(() -> read(workerLog)).isZero();
			assertThat(reports.get(worker)).exists();
			Properties report = new Properties();
			try (InputStream input = Files.newInputStream(reports.get(worker))) {
				report.load(input);
			}
			assertThat(report.getProperty("status")).isEqualTo("PASS");
			results.add(report);
		}
		return results;
	}

	private static ProcessBuilder process(String kind, int worker, Path report, Path log) {
		String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
		String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
		return new ProcessBuilder(java, "-Xrs", "-cp", classPath, MultiProcessStressWorker.class.getName(), kind,
				endpoint.getHost(), Integer.toString(endpoint.getPort()), Integer.toString(worker),
				report.toAbsolutePath().toString())
			.redirectErrorStream(true)
			.redirectOutput(log.toFile());
	}

	private static String read(Path path) {
		try {
			return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			return "Unable to read " + path + ": " + ex;
		}
	}

}

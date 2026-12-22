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
package io.github.easyredis.upgrade;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** Drives two immutable Git-revision dependency classpaths against one real Redis. */
class UpgradeCompatibilityIT {

	private static final List<String> FIXTURES = List.of(
			"easy-redis-serializer-jackson/src/test/resources/compatibility/serializer-v1.properties",
			"easy-redis-serializer-fastjson2/src/test/resources/compatibility/serializer-v1.properties",
			"easy-redis-serializer-kryo/src/test/resources/compatibility/serializer-v1.properties",
			"easy-redis-core/src/test/resources/compatibility/cache-null-v1.properties",
			"easy-redis-cache/src/test/resources/compatibility/cache-format-v1.properties",
			"easy-redis-bloom/src/test/resources/compatibility/bloom-format-v1.properties",
			"easy-redis-autoconfigure-boot2/src/test/resources/compatibility/configuration-metadata-v1.json",
			"easy-redis-autoconfigure-boot3/src/test/resources/compatibility/configuration-metadata-v1.json");

	private final Path evidenceDir = requiredPath("evidenceDir");

	private final Map<Process, Path> workerLogs = new HashMap<>();

	private final String oldClasspath = requiredText("oldClasspath");

	private final String newClasspath = requiredText("newClasspath");

	private final String oldRevision = requiredProperty("oldRevision");

	private final String newRevision = requiredProperty("newRevision");

	private final String oldCommit = requiredProperty("oldCommit");

	private final String newCommit = requiredProperty("newCommit");

	@Test
	@Timeout(value = 10, unit = TimeUnit.MINUTES)
	void gitRevisionUpgradeMixedWorkloadAndRollback() throws Exception {
		assertFalse(this.oldCommit.equals(this.newCommit), "Git revisions must be distinct");
		assertFalse(this.oldRevision.equals(this.newRevision), "Maven revisions must be distinct");
		assertTrue(UpgradeCompatibilityWorkerClient.codeSource(EasyRedisClient.class, this.newRevision)
			.contains(this.newRevision), "Consumer must compile and run against the new revision");
		compareFixtures();
		Files.createDirectories(this.evidenceDir.resolve("stages"));
		for (String stage : List.of("old-seed.properties", "new-upgrade.properties", "old-mixed-old.properties",
				"new-mixed-new.properties", "old-rollback.properties")) {
			assertFalse(Files.exists(this.evidenceDir.resolve("stages").resolve(stage)),
					"Evidence directory must not contain a stale stage report: " + stage);
		}

		try (RedisTestEnvironment redis = RedisTestEnvironment.start()) {
			String redisUri = redis.getTopology().getSeedEndpoint().toRedisUri(Duration.ofSeconds(10)).toString();
			await(startWorker("seed", "old", this.oldClasspath, this.oldRevision, this.oldCommit, redisUri));
			await(startWorker("upgrade", "new", this.newClasspath, this.newRevision, this.newCommit, redisUri));

			Process oldMixed = null;
			Process newMixed = null;
			try {
				oldMixed = startWorker("mixed-old", "old", this.oldClasspath, this.oldRevision, this.oldCommit,
						redisUri);
				newMixed = startWorker("mixed-new", "new", this.newClasspath, this.newRevision, this.newCommit,
						redisUri);
				await(oldMixed);
				await(newMixed);
			}
			finally {
				stop(newMixed);
				stop(oldMixed);
			}
			await(startWorker("rollback", "old", this.oldClasspath, this.oldRevision, this.oldCommit, redisUri));

			Path diagnostics = redis.captureDiagnostics();
			Files.copy(diagnostics, this.evidenceDir.resolve("redis-diagnostics.txt"),
					StandardCopyOption.REPLACE_EXISTING);
			writeSummary(redisUri);
		}
	}

	private Process startWorker(String mode, String side, String classpath, String revision, String commit,
			String redisUri) throws IOException {
		String java = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java").toString();
		Path testClasses = Path.of(System.getProperty("user.dir"), "target", "test-classes")
			.toAbsolutePath()
			.normalize();
		Path log = this.evidenceDir.resolve("worker-" + mode + ".log");
		List<String> command = new ArrayList<>();
		command.add(java);
		addProperty(command, "mode", mode);
		addProperty(command, "side", side);
		addProperty(command, "redisUri", redisUri);
		addProperty(command, "evidenceDir", this.evidenceDir.toString());
		addProperty(command, "oldFixtures", requiredProperty("oldFixtures"));
		addProperty(command, "newFixtures", requiredProperty("newFixtures"));
		addProperty(command, "revision", revision);
		addProperty(command, "commit", commit);
		addProperty(command, "stageTimeoutSeconds", "180");
		command.add("-cp");
		command.add(testClasses + File.pathSeparator + classpath.trim());
		command.add(UpgradeCompatibilityWorker.class.getName());
		Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
		this.workerLogs.put(process, log);
		System.out.printf("Started %s worker pid=%d revision=%s log=%s%n", mode, process.pid(), revision, log);
		return process;
	}

	private void await(Process process) throws Exception {
		final boolean exited;
		try {
			exited = process.waitFor(240, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			stop(process);
			Thread.currentThread().interrupt();
			throw ex;
		}
		if (!exited) {
			stop(process);
			fail("Worker timed out; evidence: " + this.evidenceDir);
		}
		if (process.exitValue() != 0) {
			Path log = this.workerLogs.get(process);
			fail("Worker exited " + process.exitValue() + "; log=" + log + System.lineSeparator() + logTail(log));
		}
	}

	private void writeSummary(String redisUri) throws IOException {
		Properties seed = stage("old-seed.properties", "old");
		Properties upgrade = stage("new-upgrade.properties", "new");
		Properties oldMixed = stage("old-mixed-old.properties", "old");
		Properties newMixed = stage("new-mixed-new.properties", "new");
		Properties rollback = stage("old-rollback.properties", "old");
		assertEquals("0", seed.getProperty("loaderCalls"));
		assertEquals("0", upgrade.getProperty("loaderCalls"));
		assertEquals("0", oldMixed.getProperty("loaderCalls"));
		assertEquals("0", newMixed.getProperty("loaderCalls"));
		assertEquals("0", rollback.getProperty("loaderCalls"));
		assertTrue(Long.parseLong(oldMixed.getProperty("cacheSubscriptionSubscribers")) >= 2,
				"Old mixed writer ran before both Redis subscriptions were ready");
		assertTrue(Long.parseLong(newMixed.getProperty("cacheSubscriptionSubscribers")) >= 2,
				"New mixed writer ran before both Redis subscriptions were ready");

		Properties summary = UpgradeCompatibilityWorkerClient.properties("status", "PASS", "oldWriteNewRead",
				upgrade.getProperty("oldWriteNewRead"), "newWriteOldRead", rollback.getProperty("newWriteOldRead"),
				"oldToNewCacheInvalidation", newMixed.getProperty("oldToNewCacheInvalidation"),
				"newToOldCacheInvalidation", oldMixed.getProperty("newToOldCacheInvalidation"), "bloomBidirectional",
				Boolean.toString("true".equals(oldMixed.getProperty("bloomBidirectional"))
						&& "true".equals(newMixed.getProperty("bloomBidirectional"))),
				"boot3ExpandContract", upgrade.getProperty("boot3ExpandContract"), "freshOldRollback",
				rollback.getProperty("freshOldRollback"), "fixturesByteIdentical", "true", "rollbackBarrier",
				"NOT_REQUIRED_BOTH_FORMATS_V1", "formatVersion", "1", "realRedisMode", "STANDALONE", "redisUri",
				redisUri, "oldCommit", this.oldCommit, "newCommit", this.newCommit, "oldRevision", this.oldRevision,
				"newRevision", this.newRevision, "artifactKind", "GIT_REVISION_NOT_RELEASE");
		for (String key : List.of("oldWriteNewRead", "newWriteOldRead", "oldToNewCacheInvalidation",
				"newToOldCacheInvalidation", "bloomBidirectional", "boot3ExpandContract", "freshOldRollback",
				"fixturesByteIdentical")) {
			assertEquals("true", summary.getProperty(key), "Missing compatibility assertion " + key);
		}
		new UpgradeCompatibilityWorkerClient(this.evidenceDir, Duration.ofSeconds(1)).report("summary.properties",
				summary);
	}

	private Properties stage(String filename, String expectedSide) throws IOException {
		Properties properties = new Properties();
		Path file = this.evidenceDir.resolve("stages").resolve(filename);
		try (InputStream input = Files.newInputStream(file)) {
			properties.load(input);
		}
		assertEquals("PASS", properties.getProperty("status"), filename + " did not pass");
		assertEquals(expectedSide, properties.getProperty("side"));
		String expectedRevision = "old".equals(expectedSide) ? this.oldRevision : this.newRevision;
		String expectedCommit = "old".equals(expectedSide) ? this.oldCommit : this.newCommit;
		assertEquals(expectedRevision, properties.getProperty("revision"));
		assertEquals(expectedCommit, properties.getProperty("commit"));
		assertEquals("1", properties.getProperty("formatVersion"));
		for (String key : List.of("coreCodeSource", "cacheCodeSource", "bloomCodeSource", "serializerCodeSource",
				"boot3CodeSource")) {
			String evidence = properties.getProperty(key);
			int separator = evidence.lastIndexOf("#sha256=");
			assertTrue(separator > 0, key + " must bind path and SHA-256");
			Path jar = Path.of(evidence.substring(0, separator));
			assertTrue(Files.isRegularFile(jar), key + " JAR does not exist: " + jar);
			assertTrue(jar.getFileName().toString().contains("-" + expectedRevision), key + " has wrong revision");
			String recordedHash = evidence.substring(separator + "#sha256=".length());
			assertTrue(recordedHash.matches("[0-9a-f]{64}"), key + " has malformed SHA-256");
			assertEquals(recordedHash, UpgradeCompatibilityWorkerClient.sha256(jar),
					key + " SHA-256 mismatch");
		}
		return properties;
	}

	private void compareFixtures() throws IOException {
		Path oldRoot = requiredPath("oldFixtures");
		Path newRoot = requiredPath("newFixtures");
		Properties hashes = new Properties();
		for (String relative : FIXTURES) {
			Path oldFile = oldRoot.resolve(relative);
			Path newFile = newRoot.resolve(relative);
			assertTrue(Files.isRegularFile(oldFile), "Missing old fixture " + oldFile);
			assertTrue(Files.isRegularFile(newFile), "Missing new fixture " + newFile);
			assertEquals(-1, Files.mismatch(oldFile, newFile), "Fixture differs between revisions: " + relative);
			hashes.setProperty(relative, UpgradeCompatibilityWorkerClient.sha256(oldFile));
		}
		new UpgradeCompatibilityWorkerClient(this.evidenceDir, Duration.ofSeconds(1))
			.report("fixtures-sha256.properties", hashes);
	}

	private static void stop(Process process) throws InterruptedException {
		if (process != null && process.isAlive()) {
			process.destroy();
			if (!process.waitFor(5, TimeUnit.SECONDS)) {
				process.destroyForcibly();
				process.waitFor(5, TimeUnit.SECONDS);
			}
		}
	}

	private static void addProperty(List<String> command, String name, String value) {
		command.add("-Deasyredis.upgrade." + name + "=" + value);
	}

	private static String requiredProperty(String name) {
		String value = System.getProperty("easyredis.upgrade." + name);
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("Missing system property easyredis.upgrade." + name);
		}
		return value;
	}

	private static Path requiredPath(String name) {
		return Path.of(requiredProperty(name)).toAbsolutePath().normalize();
	}

	private static String requiredText(String name) {
		try {
			return Files.readString(requiredPath(name), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new java.io.UncheckedIOException("Cannot read required classpath file " + name, ex);
		}
	}

	private static String logTail(Path log) throws IOException {
		if (!Files.isRegularFile(log)) {
			return "No worker log was created";
		}
		List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
		return String.join(System.lineSeparator(), lines.subList(Math.max(0, lines.size() - 80), lines.size()));
	}

	private static boolean isWindows() {
		return System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win");
	}

}

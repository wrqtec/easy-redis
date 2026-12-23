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
package io.github.easyredis.upgrade.boot2;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static io.github.easyredis.upgrade.boot2.Boot2UpgradeCompatibilitySupport.required;
import static io.github.easyredis.upgrade.boot2.Boot2UpgradeCompatibilitySupport.requiredPath;
import static io.github.easyredis.upgrade.boot2.Boot2UpgradeCompatibilitySupport.requiredText;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** Drives old seed, new dynamic upgrade and fresh old rollback against real Redis. */
class Boot2UpgradeCompatibilityIT {

	@Test
	@Timeout(300)
	void boot2DynamicConfigurationSurvivesUpgradeAndFreshRollback() throws Exception {
		Path evidenceDir = requiredPath("evidenceDir");
		Files.createDirectories(evidenceDir);
		for (String report : List.of("old-seed.properties", "new-upgrade.properties", "old-rollback.properties")) {
			Files.deleteIfExists(evidenceDir.resolve("stages").resolve(report));
		}
		Files.deleteIfExists(evidenceDir.resolve("summary.properties"));
		String oldClasspath = requiredText("oldClasspath");
		String newClasspath = requiredText("newClasspath");
		String oldRevision = required("oldRevision");
		String newRevision = required("newRevision");
		String oldCommit = required("oldCommit");
		String newCommit = required("newCommit");
		requireRevisionClasspath(oldClasspath, oldRevision, "old");
		requireRevisionClasspath(newClasspath, newRevision, "new");

		Properties oldSeed;
		Properties newUpgrade;
		Properties oldRollback;
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build();
		try (RedisTestEnvironment redis = RedisTestEnvironment.start(config)) {
			String redisUri = redis.getTopology().getSeedEndpoint().toString();
			oldSeed = runStage(evidenceDir, "old-seed", "seed", "old", oldClasspath, redisUri);
			assertStage(oldSeed, "old-seed", "seed", "old", oldRevision, oldCommit);
			assertTrueFlag(oldSeed, "oldWrite");

			newUpgrade = runStage(evidenceDir, "new-upgrade", "upgrade", "new", newClasspath, redisUri);
			assertStage(newUpgrade, "new-upgrade", "upgrade", "new", newRevision, newCommit);
			assertTrueFlag(newUpgrade, "oldWriteNewRead");
			assertTrueFlag(newUpgrade, "boot2ExpandContract");
			assertTrueFlag(newUpgrade, "newWrite");
			assertTrueFlag(newUpgrade, "expandSuccess");
			assertTrueFlag(newUpgrade, "expandChanged");
			assertTrueFlag(newUpgrade, "contractSuccess");
			assertTrueFlag(newUpgrade, "contractChanged");

			oldRollback = runStage(evidenceDir, "old-rollback", "rollback", "old", oldClasspath, redisUri);
			assertStage(oldRollback, "old-rollback", "rollback", "old", oldRevision, oldCommit);
			assertTrueFlag(oldRollback, "newWriteOldRead");
			assertTrueFlag(oldRollback, "freshOldRollback");
		}

		Properties summary = Boot2UpgradeCompatibilitySupport.properties("status", "PASS", "skipped", "0",
				"boot2ExpandContract", newUpgrade.getProperty("boot2ExpandContract"), "oldWriteNewRead",
				newUpgrade.getProperty("oldWriteNewRead"), "newWriteOldRead",
				oldRollback.getProperty("newWriteOldRead"), "freshOldRollback",
				oldRollback.getProperty("freshOldRollback"), "realRedisMode", "STANDALONE", "formatVersion", "1",
				"artifactKind", "GIT_REVISION_NOT_RELEASE", "oldRevision", oldRevision, "newRevision", newRevision,
				"oldCommit", oldCommit, "newCommit", newCommit);
		copyArtifactEvidence(summary, "old", oldRollback);
		copyArtifactEvidence(summary, "new", newUpgrade);
		new Boot2UpgradeCompatibilitySupport(evidenceDir).summary(summary);
	}

	private static Properties runStage(Path evidenceDir, String stage, String mode, String side, String classpath,
			String redisUri) throws Exception {
		Path log = evidenceDir.resolve("logs").resolve(stage + ".log");
		Files.createDirectories(log.getParent());
		Path testClasses = Path
			.of(Boot2UpgradeCompatibilityIT.class.getProtectionDomain().getCodeSource().getLocation().toURI());
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java").toString());
		command.add("-cp");
		command.add(testClasses + File.pathSeparator + classpath);
		addProperty(command, "mode", mode);
		addProperty(command, "side", side);
		addProperty(command, "redisUri", redisUri);
		addProperty(command, "evidenceDir", evidenceDir.toString());
		for (String name : List.of("oldRevision", "newRevision", "oldCommit", "newCommit")) {
			addProperty(command, name, required(name));
		}
		command.add(Boot2UpgradeCompatibilityWorker.class.getName());
		Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
		if (!process.waitFor(3, TimeUnit.MINUTES)) {
			stop(process);
			fail("Boot 2 worker timed out: " + stage + System.lineSeparator() + logTail(log));
		}
		if (process.exitValue() != 0) {
			fail("Boot 2 worker failed: " + stage + ", exit=" + process.exitValue() + System.lineSeparator()
					+ logTail(log));
		}
		return Boot2UpgradeCompatibilitySupport.loadStage(evidenceDir, stage + ".properties");
	}

	private static void assertStage(Properties report, String stage, String mode, String side, String revision,
			String commit) {
		assertEquals("PASS", report.getProperty("status"), stage);
		assertEquals("0", report.getProperty("skipped"), stage);
		assertEquals(mode, report.getProperty("mode"), stage);
		assertEquals(side, report.getProperty("side"), stage);
		assertEquals(revision, report.getProperty("revision"), stage);
		assertEquals(commit, report.getProperty("commit"), stage);
		assertEquals("STANDALONE", report.getProperty("realRedisMode"), stage);
		assertEquals("1", report.getProperty("formatVersion"), stage);
		assertEquals("GIT_REVISION_NOT_RELEASE", report.getProperty("artifactKind"), stage);
		assertEquals("52", report.getProperty("boot2BytecodeMajor"), stage);
		for (String name : List.of("coreCodeSource", "boot2CodeSource", "serializerCodeSource")) {
			String codeSource = report.getProperty(name);
			assertTrue(codeSource != null && codeSource.contains("-" + revision),
					() -> stage + " has cross-revision " + name + ": " + codeSource);
			assertTrue(codeSource.matches(".*#sha256=[0-9a-f]{64}"),
					() -> stage + " lacks a SHA-256 digest for " + name + ": " + codeSource);
		}
	}

	private static void copyArtifactEvidence(Properties summary, String side, Properties stage) {
		summary.setProperty(side + "CoreCodeSource", stage.getProperty("coreCodeSource"));
		summary.setProperty(side + "Boot2CodeSource", stage.getProperty("boot2CodeSource"));
		summary.setProperty(side + "SerializerCodeSource", stage.getProperty("serializerCodeSource"));
		summary.setProperty(side + "Boot2BytecodeMajor", stage.getProperty("boot2BytecodeMajor"));
	}

	private static void requireRevisionClasspath(String classpath, String revision, String side) {
		for (String entry : classpath.split(Pattern.quote(File.pathSeparator))) {
			String filename = Path.of(entry).getFileName().toString();
			if (filename.startsWith("easy-redis-") && filename.endsWith(".jar")) {
				assertTrue(filename.contains("-" + revision),
						() -> side + " classpath contains cross-revision artifact " + entry);
			}
		}
	}

	private static void assertTrueFlag(Properties report, String name) {
		assertEquals("true", report.getProperty(name), () -> name + " was not true: " + report);
	}

	private static void stop(Process process) throws InterruptedException {
		process.destroy();
		if (!process.waitFor(5, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			process.waitFor(5, TimeUnit.SECONDS);
		}
	}

	private static void addProperty(List<String> command, String name, String value) {
		command.add("-Deasyredis.upgrade." + name + "=" + value);
	}

	private static String logTail(Path log) throws IOException {
		if (!Files.isRegularFile(log)) {
			return "No worker log was created";
		}
		List<String> lines = Files.readAllLines(log, Charset.defaultCharset());
		return String.join(System.lineSeparator(), lines.subList(Math.max(0, lines.size() - 80), lines.size()));
	}

	private static boolean isWindows() {
		return System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
	}

}

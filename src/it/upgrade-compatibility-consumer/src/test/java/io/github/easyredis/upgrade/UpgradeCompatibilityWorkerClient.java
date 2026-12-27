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

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Properties;

/** File-based process coordination and evidence for the external revision consumer. */
final class UpgradeCompatibilityWorkerClient {

	private final Path evidenceDir;

	private final Duration timeout;

	UpgradeCompatibilityWorkerClient(Path evidenceDir, Duration timeout) {
		this.evidenceDir = Objects.requireNonNull(evidenceDir, "evidenceDir must not be null");
		this.timeout = Objects.requireNonNull(timeout, "timeout must not be null");
	}

	Path evidenceDir() {
		return this.evidenceDir;
	}

	void marker(String name, String contents) throws IOException {
		Path marker = this.evidenceDir.resolve("markers").resolve(name + ".properties");
		writeAtomically(marker, contents.getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	String awaitMarker(String name) throws IOException, InterruptedException {
		Path marker = this.evidenceDir.resolve("markers").resolve(name + ".properties");
		long deadline = System.nanoTime() + this.timeout.toNanos();
		while (!Files.isRegularFile(marker)) {
			if (System.nanoTime() >= deadline) {
				throw new IllegalStateException("Timed out waiting for marker " + marker);
			}
			Thread.sleep(50);
		}
		return Files.readString(marker, java.nio.charset.StandardCharsets.UTF_8);
	}

	void report(String filename, Properties properties) throws IOException {
		java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
		properties.store(output, "ER-512 Git-revision compatibility evidence");
		writeAtomically(this.evidenceDir.resolve("stages").resolve(filename), output.toByteArray());
	}

	static Properties properties(String... keysAndValues) {
		if (keysAndValues.length % 2 != 0) {
			throw new IllegalArgumentException("keysAndValues must contain pairs");
		}
		Properties properties = new Properties();
		for (int index = 0; index < keysAndValues.length; index += 2) {
			properties.setProperty(keysAndValues[index], keysAndValues[index + 1]);
		}
		return properties;
	}

	static String codeSource(Class<?> type, String expectedRevision) {
		try {
			Path location = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI())
				.toAbsolutePath()
				.normalize();
			String filename = location.getFileName().toString();
			if (!filename.endsWith(".jar") || !filename.contains("-" + expectedRevision)) {
				throw new IllegalStateException(
						type.getName() + " was not loaded from revision " + expectedRevision + ": " + location);
			}
			return location + "#sha256=" + sha256(location);
		}
		catch (Exception ex) {
			throw new IllegalStateException("Cannot verify code source for " + type.getName(), ex);
		}
	}

	static String sha256(Path file) throws IOException {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			try (InputStream input = Files.newInputStream(file)) {
				byte[] buffer = new byte[8192];
				int read;
				while ((read = input.read(buffer)) >= 0) {
					digest.update(buffer, 0, read);
				}
			}
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is unavailable", ex);
		}
	}

	private static void writeAtomically(Path target, byte[] bytes) throws IOException {
		Files.createDirectories(target.getParent());
		Path temporary = target.resolveSibling(target.getFileName() + "." + ProcessHandle.current().pid() + ".tmp");
		Files.write(temporary, bytes);
		try {
			Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (java.nio.file.AtomicMoveNotSupportedException ex) {
			Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

}

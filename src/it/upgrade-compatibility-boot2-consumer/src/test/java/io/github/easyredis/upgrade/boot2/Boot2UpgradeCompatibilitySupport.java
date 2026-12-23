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

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** File-based evidence and artifact identity checks for the Boot 2 consumer. */
final class Boot2UpgradeCompatibilitySupport {

	private final Path evidenceDir;

	Boot2UpgradeCompatibilitySupport(Path evidenceDir) {
		this.evidenceDir = Objects.requireNonNull(evidenceDir, "evidenceDir must not be null");
	}

	void stageReport(String filename, Properties properties) throws IOException {
		report(this.evidenceDir.resolve("stages").resolve(filename), properties);
	}

	void summary(Properties properties) throws IOException {
		report(this.evidenceDir.resolve("summary.properties"), properties);
	}

	static Properties loadStage(Path evidenceDir, String filename) throws IOException {
		Properties properties = new Properties();
		Path report = evidenceDir.resolve("stages").resolve(filename);
		try (InputStream input = Files.newInputStream(report)) {
			properties.load(input);
		}
		return properties;
	}

	static Properties properties(String... keysAndValues) {
		if ((keysAndValues.length & 1) != 0) {
			throw new IllegalArgumentException("Properties require key/value pairs");
		}
		Properties properties = new Properties();
		for (int index = 0; index < keysAndValues.length; index += 2) {
			properties.setProperty(keysAndValues[index], keysAndValues[index + 1]);
		}
		return properties;
	}

	static String required(String suffix) {
		String value = System.getProperty("easyredis.upgrade." + suffix);
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("Missing easyredis.upgrade." + suffix);
		}
		return value;
	}

	static Path requiredPath(String suffix) {
		return Path.of(required(suffix)).toAbsolutePath().normalize();
	}

	static String requiredText(String suffix) {
		try {
			String value = Files.readString(requiredPath(suffix), StandardCharsets.UTF_8);
			if (value.isBlank()) {
				throw new IllegalArgumentException("Empty easyredis.upgrade." + suffix + " file");
			}
			return value.trim();
		}
		catch (IOException ex) {
			throw new java.io.UncheckedIOException("Cannot read easyredis.upgrade." + suffix, ex);
		}
	}

	static String codeSource(Class<?> type, String expectedRevision) {
		Path location = codeSourceLocation(type, expectedRevision);
		try {
			return location + "#sha256=" + sha256(location);
		}
		catch (IOException ex) {
			throw new java.io.UncheckedIOException("Cannot hash " + location, ex);
		}
	}

	static int requireJava8Bytecode(Class<?> type, String expectedRevision) {
		Path location = codeSourceLocation(type, expectedRevision);
		String entryName = type.getName().replace('.', '/') + ".class";
		try (JarFile jar = new JarFile(location.toFile())) {
			JarEntry entry = jar.getJarEntry(entryName);
			require(entry != null, () -> "Missing " + entryName + " in " + location);
			try (DataInputStream input = new DataInputStream(jar.getInputStream(entry))) {
				require(input.readInt() == 0xCAFEBABE, () -> "Invalid class file " + entryName);
				input.readUnsignedShort();
				int major = input.readUnsignedShort();
				require(major == 52, () -> type.getName() + " must retain Java 8 bytecode, found major " + major);
				return major;
			}
		}
		catch (IOException ex) {
			throw new java.io.UncheckedIOException("Cannot inspect bytecode in " + location, ex);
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

	static void require(boolean condition, String message) {
		if (!condition) {
			throw new IllegalStateException(message);
		}
	}

	private static void require(boolean condition, java.util.function.Supplier<String> message) {
		if (!condition) {
			throw new IllegalStateException(message.get());
		}
	}

	private static Path codeSourceLocation(Class<?> type, String expectedRevision) {
		try {
			URI uri = type.getProtectionDomain().getCodeSource().getLocation().toURI();
			Path location = Path.of(uri).toAbsolutePath().normalize();
			String filename = location.getFileName().toString();
			require(filename.endsWith(".jar") && filename.contains("-" + expectedRevision),
					() -> type.getName() + " was not loaded from revision " + expectedRevision + ": " + location);
			require(Files.isRegularFile(location), () -> "Code source is not a file: " + location);
			return location;
		}
		catch (java.net.URISyntaxException ex) {
			throw new IllegalStateException("Cannot verify code source for " + type.getName(), ex);
		}
	}

	private static void report(Path target, Properties properties) throws IOException {
		Files.createDirectories(target.getParent());
		Path temporary = target.resolveSibling(target.getFileName() + "." + ProcessHandle.current().pid() + ".tmp");
		try (var output = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
			properties.store(output, null);
		}
		try {
			Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (java.nio.file.AtomicMoveNotSupportedException ex) {
			Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

}

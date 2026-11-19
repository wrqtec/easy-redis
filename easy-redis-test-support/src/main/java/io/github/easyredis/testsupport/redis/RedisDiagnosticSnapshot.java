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
package io.github.easyredis.testsupport.redis;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable point-in-time diagnostics containing every endpoint probe, container log and
 * capture error. The plain-text representation is suitable for CI failure artifacts and
 * does not require a JSON dependency.
 *
 * @author Easy Redis contributors
 */
public final class RedisDiagnosticSnapshot {

	private final Instant capturedAt;

	private final RedisDeploymentMode mode;

	private final boolean running;

	private final String topology;

	private final List<RedisProbeResult> probes;

	private final Map<String, String> containerLogs;

	private final List<String> errors;

	RedisDiagnosticSnapshot(Instant capturedAt, RedisDeploymentMode mode, boolean running, String topology,
			List<RedisProbeResult> probes, Map<String, String> containerLogs, List<String> errors) {
		this.capturedAt = capturedAt;
		this.mode = mode;
		this.running = running;
		this.topology = topology;
		this.probes = Collections.unmodifiableList(new ArrayList<>(probes));
		this.containerLogs = Collections.unmodifiableMap(new LinkedHashMap<>(containerLogs));
		this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
	}

	/**
	 * Create a diagnostics value object for custom capture pipelines.
	 * @param capturedAt capture timestamp
	 * @param mode deployment mode
	 * @param running whether the environment considered itself running
	 * @param topology rendered topology, including announce mappings
	 * @param probes all endpoint probe outcomes
	 * @param containerLogs logs keyed by node or container id
	 * @param errors capture failures
	 * @return an immutable snapshot
	 */
	public static RedisDiagnosticSnapshot of(Instant capturedAt, RedisDeploymentMode mode, boolean running,
			String topology, List<RedisProbeResult> probes, Map<String, String> containerLogs, List<String> errors) {
		Objects.requireNonNull(capturedAt, "capturedAt must not be null");
		Objects.requireNonNull(mode, "mode must not be null");
		Objects.requireNonNull(probes, "probes must not be null");
		Objects.requireNonNull(containerLogs, "containerLogs must not be null");
		Objects.requireNonNull(errors, "errors must not be null");
		return new RedisDiagnosticSnapshot(capturedAt, mode, running, topology, probes, containerLogs, errors);
	}

	/**
	 * Return the capture timestamp.
	 * @return capture time
	 */
	public Instant getCapturedAt() {
		return this.capturedAt;
	}

	/**
	 * Return the deployment mode.
	 * @return deployment mode
	 */
	public RedisDeploymentMode getMode() {
		return this.mode;
	}

	/**
	 * Return whether the fixture was running at capture time.
	 * @return running state
	 */
	public boolean isRunning() {
		return this.running;
	}

	/**
	 * Return the complete rendered topology and address mappings.
	 * @return topology text
	 */
	public String getTopology() {
		return this.topology;
	}

	/**
	 * Return probe results for all nodes, including failed probes.
	 * @return immutable probe results
	 */
	public List<RedisProbeResult> getProbes() {
		return this.probes;
	}

	/**
	 * Return logs keyed by container/node id.
	 * @return immutable logs
	 */
	public Map<String, String> getContainerLogs() {
		return this.containerLogs;
	}

	/**
	 * Return non-fatal diagnostic capture failures.
	 * @return immutable error messages
	 */
	public List<String> getErrors() {
		return this.errors;
	}

	/**
	 * Atomically write this snapshot where the file system supports atomic moves.
	 * Existing files are replaced and parent directories are created.
	 * @param target destination file
	 * @return the written path
	 * @throws IOException if the report cannot be persisted
	 */
	public Path writeTo(Path target) throws IOException {
		Objects.requireNonNull(target, "target must not be null");
		Path absolute = target.toAbsolutePath();
		Path parent = absolute.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		Path temporary = Files.createTempFile(parent, absolute.getFileName().toString(), ".tmp");
		try {
			Files.write(temporary, toString().getBytes(StandardCharsets.UTF_8));
			try {
				Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			catch (AtomicMoveNotSupportedException ex) {
				Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING);
			}
			return absolute;
		}
		finally {
			Files.deleteIfExists(temporary);
		}
	}

	@Override
	public String toString() {
		StringBuilder text = new StringBuilder(4096);
		text.append("Easy Redis diagnostic snapshot\n");
		text.append("capturedAt=").append(this.capturedAt).append('\n');
		text.append("mode=").append(this.mode).append(", running=").append(this.running).append('\n');
		text.append("topology=").append(this.topology).append("\n\n== Endpoint probes ==\n");
		for (RedisProbeResult probe : this.probes) {
			text.append(probe).append('\n');
		}
		text.append("\n== Capture errors ==\n");
		for (String error : this.errors) {
			text.append(error).append('\n');
		}
		text.append("\n== Container logs ==\n");
		for (Map.Entry<String, String> log : this.containerLogs.entrySet()) {
			text.append("\n--- ").append(log.getKey()).append(" ---\n").append(log.getValue()).append('\n');
		}
		return text.toString();
	}

}

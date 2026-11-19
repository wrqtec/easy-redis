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

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import io.github.easyredis.testsupport.redis.internal.ResourceStack;

/**
 * Captures complete fixture state without allowing a broken Docker daemon or a
 * partitioned node to hide the original test failure.
 *
 * @author Easy Redis contributors
 */
public final class RedisDiagnostics {

	private final RedisTestConfig config;

	private final RedisTopology topology;

	private final ResourceStack resources;

	private final BooleanSupplier running;

	RedisDiagnostics(RedisTestConfig config, RedisTopology topology, ResourceStack resources, BooleanSupplier running) {
		this.config = config;
		this.topology = topology;
		this.resources = resources;
		this.running = running;
	}

	/**
	 * Capture probes and logs. Probe failures are represented in the snapshot; unexpected
	 * capture failures are appended to its error section.
	 * @return a complete immutable snapshot
	 */
	public RedisDiagnosticSnapshot capture() {
		List<RedisProbeResult> probes = new ArrayList<>();
		List<String> errors = new ArrayList<>();
		for (RedisNode node : this.topology.getNodes()) {
			try {
				probes.add(RedisProbes.probe(node, this.topology.getMasterName(), this.config.getProbeTimeout()));
			}
			catch (RuntimeException ex) {
				errors.add("Probe capture failed for " + node.getId() + ": " + ex);
			}
		}
		try {
			return RedisDiagnosticSnapshot.of(Instant.now(), this.config.getMode(), this.running.getAsBoolean(),
					this.topology.toString(), probes, this.resources.captureLogs(this.config.getShutdownTimeout()),
					errors);
		}
		catch (RuntimeException ex) {
			errors.add("Log capture failed: " + ex);
			return RedisDiagnosticSnapshot.of(Instant.now(), this.config.getMode(), this.running.getAsBoolean(),
					this.topology.toString(), probes, Collections.<String, String>emptyMap(), errors);
		}
	}

	/**
	 * Capture and persist a failure report. The original test exception should be
	 * retained by the caller; this method returns the report path on success.
	 * @param fileName file name inside the configured diagnostics directory
	 * @return the absolute written path
	 */
	public Path captureTo(String fileName) {
		Path target = this.config.getDiagnosticDirectory().resolve(fileName);
		try {
			return capture().writeTo(target);
		}
		catch (Exception ex) {
			throw new IllegalStateException("Unable to write Redis failure diagnostics to " + target, ex);
		}
	}

}

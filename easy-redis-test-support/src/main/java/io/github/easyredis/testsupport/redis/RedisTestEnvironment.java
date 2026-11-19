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
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;

import io.github.easyredis.testsupport.redis.internal.ConcurrentCloseGuard;
import io.github.easyredis.testsupport.redis.internal.DockerTopologyFactory;
import io.github.easyredis.testsupport.redis.internal.ResourceStack;

/**
 * Owns one real Redis deployment and its Docker, proxy, diagnostics and shutdown
 * resources. Instances are independent; use one instance per integration-test class or
 * suite and close it deterministically.
 *
 * @author Easy Redis contributors
 */
public final class RedisTestEnvironment implements AutoCloseable {

	private final RedisTestConfig config;

	private final RedisTopology topology;

	private final RedisFaultController faults;

	private final ResourceStack resources;

	private final RedisDiagnostics diagnostics;

	private final ConcurrentCloseGuard lifecycle = new ConcurrentCloseGuard();

	private RedisTestEnvironment(RedisTestConfig config, DockerTopologyFactory.Started started) {
		this.config = config;
		this.topology = started.getTopology();
		this.faults = started.getFaults();
		this.resources = started.getResources();
		this.diagnostics = new RedisDiagnostics(config, this.topology, this.resources, new BooleanSupplier() {
			@Override
			public boolean getAsBoolean() {
				return RedisTestEnvironment.this.lifecycle.isRunning();
			}
		});
	}

	/**
	 * Start Standalone Redis using default configuration.
	 * @return the running environment
	 */
	public static RedisTestEnvironment start() {
		return start(RedisDeploymentMode.STANDALONE);
	}

	/**
	 * Start a real deployment using default configuration.
	 * @param mode deployment mode
	 * @return the running environment
	 */
	public static RedisTestEnvironment start(RedisDeploymentMode mode) {
		return start(RedisTestConfig.builder(mode).build());
	}

	/**
	 * Require Docker and start all Redis, Sentinel and proxy containers. Docker
	 * unavailability is always a startup failure, never a skipped test.
	 * @param config immutable environment configuration
	 * @return the running environment
	 */
	public static RedisTestEnvironment start(RedisTestConfig config) {
		return new RedisTestEnvironment(config, new DockerTopologyFactory(config).start());
	}

	/**
	 * Return the immutable settings used to create this environment.
	 * @return the environment configuration
	 */
	public RedisTestConfig getConfig() {
		return this.config;
	}

	/**
	 * Return every announced, direct and client endpoint in the deployment.
	 * @return the immutable running topology
	 */
	public RedisTopology getTopology() {
		return this.topology;
	}

	/**
	 * Return bounded real-container and proxy failure-injection operations.
	 * @return the fault controller
	 */
	public RedisFaultController faults() {
		return this.faults;
	}

	/**
	 * Return whether close has not yet completed on this environment.
	 * @return {@code true} until shutdown begins
	 */
	public boolean isRunning() {
		return this.lifecycle.isRunning();
	}

	/**
	 * Capture an all-node diagnostic report while the environment is running.
	 * @return path of the written plain-text report
	 */
	public Path captureDiagnostics() {
		return this.diagnostics.captureTo("diagnostics-" + System.currentTimeMillis() + ".txt");
	}

	/**
	 * Capture diagnostics first and then close resources in strict reverse order. All
	 * resource closes have independent deadlines. One atomic close action is shared by
	 * concurrent callers, and later callers wait for its final success or failure.
	 */
	@Override
	public void close() {
		this.lifecycle.close("Redis test environment close", closeWaitTimeout(), new Runnable() {
			@Override
			public void run() {
				closeResources();
			}
		});
	}

	private void closeResources() {
		RuntimeException diagnosticFailure = null;
		try {
			captureDiagnostics();
		}
		catch (RuntimeException ex) {
			diagnosticFailure = ex;
		}
		List<Throwable> failures = this.resources.closeReverse(this.config.getShutdownTimeout());
		if (diagnosticFailure != null || !failures.isEmpty()) {
			IllegalStateException failure = new IllegalStateException("Redis test environment did not close cleanly",
					diagnosticFailure);
			for (Throwable closeFailure : failures) {
				failure.addSuppressed(closeFailure);
			}
			throw failure;
		}
	}

	private Duration closeWaitTimeout() {
		int nodeCount = this.topology.getNodes().size();
		int resourceCount = this.resources.size();
		long timeout = saturatedAdd(1000L, saturatedMultiply(this.config.getProbeTimeout().toMillis(), nodeCount));
		timeout = saturatedAdd(timeout, saturatedMultiply(this.config.getShutdownTimeout().toMillis(), nodeCount));
		timeout = saturatedAdd(timeout, saturatedMultiply(this.config.getShutdownTimeout().toMillis(), resourceCount));
		return Duration.ofMillis(timeout);
	}

	private static long saturatedMultiply(long value, int multiplier) {
		if (value == 0L || multiplier == 0) {
			return 0L;
		}
		if (value > Long.MAX_VALUE / multiplier) {
			return Long.MAX_VALUE;
		}
		return value * multiplier;
	}

	private static long saturatedAdd(long left, long right) {
		if (Long.MAX_VALUE - left < right) {
			return Long.MAX_VALUE;
		}
		return left + right;
	}

}

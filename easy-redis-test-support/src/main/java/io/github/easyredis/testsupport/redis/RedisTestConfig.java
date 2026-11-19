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
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Objects;

/**
 * Immutable configuration for a {@link RedisTestEnvironment}. Every Docker, command,
 * probe and shutdown operation has an independent finite timeout.
 *
 * @author Easy Redis contributors
 */
public final class RedisTestConfig {

	/** System property used by the docker-verify profile. */
	public static final String DOCKER_REQUIRED_PROPERTY = "easy.redis.tests.docker-required";

	private final RedisDeploymentMode mode;

	private final String redisImage;

	private final String toxiproxyImage;

	private final boolean toxiproxyEnabled;

	private final Duration startupTimeout;

	private final Duration probeTimeout;

	private final Duration commandTimeout;

	private final Duration shutdownTimeout;

	private final Path diagnosticDirectory;

	private RedisTestConfig(Builder builder) {
		this.mode = builder.mode;
		this.redisImage = requireText(builder.redisImage, "redisImage");
		this.toxiproxyImage = requireText(builder.toxiproxyImage, "toxiproxyImage");
		this.toxiproxyEnabled = builder.toxiproxyEnabled;
		this.startupTimeout = positive(builder.startupTimeout, "startupTimeout");
		this.probeTimeout = positive(builder.probeTimeout, "probeTimeout");
		this.commandTimeout = positive(builder.commandTimeout, "commandTimeout");
		this.shutdownTimeout = positive(builder.shutdownTimeout, "shutdownTimeout");
		this.diagnosticDirectory = Objects.requireNonNull(builder.diagnosticDirectory,
				"diagnosticDirectory must not be null");
	}

	private static String requireText(String value, String name) {
		if (value == null || value.trim().isEmpty()) {
			throw new IllegalArgumentException(name + " must not be blank");
		}
		return value;
	}

	private static Duration positive(Duration value, String name) {
		Objects.requireNonNull(value, name + " must not be null");
		if (value.isZero() || value.isNegative()) {
			throw new IllegalArgumentException(name + " must be positive");
		}
		return value;
	}

	/**
	 * Start a builder for a deployment mode.
	 * @param mode the deployment mode
	 * @return a configuration builder
	 */
	public static Builder builder(RedisDeploymentMode mode) {
		return new Builder(mode);
	}

	/**
	 * Return the deployment mode.
	 * @return the mode
	 */
	public RedisDeploymentMode getMode() {
		return this.mode;
	}

	/**
	 * Return the Redis container image.
	 * @return the image name
	 */
	public String getRedisImage() {
		return this.redisImage;
	}

	/**
	 * Return the Toxiproxy container image.
	 * @return the image name
	 */
	public String getToxiproxyImage() {
		return this.toxiproxyImage;
	}

	/**
	 * Return whether client endpoints are routed through Toxiproxy.
	 * @return {@code true} when fault injection is enabled
	 */
	public boolean isToxiproxyEnabled() {
		return this.toxiproxyEnabled;
	}

	/**
	 * Return the timeout applied to each container start and topology wait.
	 * @return the startup timeout
	 */
	public Duration getStartupTimeout() {
		return this.startupTimeout;
	}

	/**
	 * Return the timeout applied to each raw Lettuce probe.
	 * @return the probe timeout
	 */
	public Duration getProbeTimeout() {
		return this.probeTimeout;
	}

	/**
	 * Return the timeout applied to Docker availability checks and exec commands.
	 * @return the command timeout
	 */
	public Duration getCommandTimeout() {
		return this.commandTimeout;
	}

	/**
	 * Return the maximum time spent closing each resource, in reverse order.
	 * @return the shutdown timeout
	 */
	public Duration getShutdownTimeout() {
		return this.shutdownTimeout;
	}

	/**
	 * Return the directory used for failure snapshots.
	 * @return the diagnostic directory
	 */
	public Path getDiagnosticDirectory() {
		return this.diagnosticDirectory;
	}

	/**
	 * Return whether the current build explicitly requires Docker. Regardless of this
	 * flag, the real fixtures never replace Docker with mocks or assumptions.
	 * @return {@code true} when docker-required is set
	 */
	public boolean isDockerRequired() {
		return Boolean.getBoolean(DOCKER_REQUIRED_PROPERTY);
	}

	/** Builder for {@link RedisTestConfig}. */
	public static final class Builder {

		private final RedisDeploymentMode mode;

		private String redisImage = System.getProperty("easy.redis.tests.redis-image",
				"redis:7.4.2-alpine@sha256:02419de7eddf55aa5bcf49efb74e88fa8d931b4d77c07eff8a6b2144472b6952");

		private String toxiproxyImage = System.getProperty("easy.redis.tests.toxiproxy-image",
				"ghcr.io/shopify/toxiproxy:2.12.0@sha256:9378ed52a28bc50edc1350f936f518f31fa95f0d15917d6eb40b8e376d1a214e");

		private boolean toxiproxyEnabled;

		private Duration startupTimeout = Duration.ofSeconds(90);

		private Duration probeTimeout = Duration.ofSeconds(5);

		private Duration commandTimeout = Duration.ofSeconds(90);

		private Duration shutdownTimeout = Duration.ofSeconds(10);

		private Path diagnosticDirectory = Paths.get("target", "redis-test-diagnostics");

		private Builder(RedisDeploymentMode mode) {
			this.mode = Objects.requireNonNull(mode, "mode must not be null");
		}

		/**
		 * Override the Redis image.
		 * @param image a Docker image name
		 * @return this builder
		 */
		public Builder redisImage(String image) {
			this.redisImage = image;
			return this;
		}

		/**
		 * Override the Toxiproxy image.
		 * @param image a Docker image name
		 * @return this builder
		 */
		public Builder toxiproxyImage(String image) {
			this.toxiproxyImage = image;
			return this;
		}

		/**
		 * Enable or disable Toxiproxy-backed client endpoints.
		 * @param enabled whether to enable fault injection
		 * @return this builder
		 */
		public Builder toxiproxyEnabled(boolean enabled) {
			this.toxiproxyEnabled = enabled;
			return this;
		}

		/**
		 * Set each container and topology startup timeout.
		 * @param timeout a positive duration
		 * @return this builder
		 */
		public Builder startupTimeout(Duration timeout) {
			this.startupTimeout = timeout;
			return this;
		}

		/**
		 * Set each Lettuce probe timeout.
		 * @param timeout a positive duration
		 * @return this builder
		 */
		public Builder probeTimeout(Duration timeout) {
			this.probeTimeout = timeout;
			return this;
		}

		/**
		 * Set each Docker availability and exec command timeout.
		 * @param timeout a positive duration
		 * @return this builder
		 */
		public Builder commandTimeout(Duration timeout) {
			this.commandTimeout = timeout;
			return this;
		}

		/**
		 * Set the timeout for closing each resource.
		 * @param timeout a positive duration
		 * @return this builder
		 */
		public Builder shutdownTimeout(Duration timeout) {
			this.shutdownTimeout = timeout;
			return this;
		}

		/**
		 * Set the failure snapshot directory.
		 * @param directory a writable directory
		 * @return this builder
		 */
		public Builder diagnosticDirectory(Path directory) {
			this.diagnosticDirectory = directory;
			return this;
		}

		/**
		 * Build an immutable validated configuration.
		 * @return the configuration
		 */
		public RedisTestConfig build() {
			return new RedisTestConfig(this);
		}

	}

}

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

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Executes the ER-131 alert-rule simulation with the real {@code promtool}: the rules in
 * {@code docs/observability/prometheus-alerts.yml} are evaluated against the synthetic
 * series in {@code docs/observability/prometheus-alerts.tests.yml}. Runs only under the
 * {@code docker-verify} profile; Docker is required and a missing daemon fails the build
 * — no assumption, mock or embedded substitute is permitted.
 *
 * @author Easy Redis contributors
 */
class PrometheusAlertRulesIT {

	private static final String IMAGE = System.getProperty("easy.redis.tests.prometheus-image",
			"quay.io/prometheus/prometheus:v2.53.0@sha256:075b1ba2c4ebb04bc3a6ab86c06ec8d8099f8fda1c96ef6d104d9bb1def1d8bc");

	@Test
	void alertRulesPassPromtoolSimulation() throws Exception {
		Path rules = locateDocsFile("prometheus-alerts.yml");
		Path tests = locateDocsFile("prometheus-alerts.tests.yml");
		try (GenericContainer<?> prometheus = new GenericContainer<>(DockerImageName.parse(IMAGE))
			.withCopyFileToContainer(MountableFile.forHostPath(rules), "/prometheus/prometheus-alerts.yml")
			.withCopyFileToContainer(MountableFile.forHostPath(tests), "/prometheus/prometheus-alerts.tests.yml")) {
			prometheus.start();
			org.testcontainers.containers.Container.ExecResult result = prometheus.execInContainer("promtool", "test",
					"rules", "prometheus-alerts.tests.yml");
			assertThat(result.getExitCode())
				.as("promtool test rules output:%n%s%s", result.getStdout(), result.getStderr())
				.isEqualTo(0);
		}
	}

	private static Path locateDocsFile(String fileName) {
		List<Path> candidates = Arrays.asList(Paths.get("docs", "observability", fileName),
				Paths.get("..", "docs", "observability", fileName));
		for (Path candidate : candidates) {
			if (Files.isRegularFile(candidate)) {
				return candidate;
			}
		}
		throw new IllegalStateException("cannot locate docs/observability/" + fileName);
	}

}

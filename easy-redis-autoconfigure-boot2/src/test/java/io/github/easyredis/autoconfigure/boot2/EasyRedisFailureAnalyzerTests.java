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
package io.github.easyredis.autoconfigure.boot2;

import java.util.Collections;
import java.util.LinkedHashMap;

import io.github.easyredis.core.config.spec.EasyRedisSpec;
import io.github.easyredis.core.config.spec.RedisSpec;
import io.github.easyredis.core.config.spec.SentinelSpec;
import io.github.easyredis.core.config.spec.SpecConverter;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import org.junit.jupiter.api.Test;

import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.diagnostics.FailureAnalyzer;
import org.springframework.core.io.support.SpringFactoriesLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Tests for {@link EasyRedisFailureAnalyzer} (ER-142): sentinel-without-master gets an
 * actionable report, and the analyzer is registered through
 * {@code META-INF/spring.factories}.
 */
class EasyRedisFailureAnalyzerTests {

	@Test
	void sentinelWithoutMasterGetsActionableAnalysis() {
		RedisSpec session = new RedisSpec();
		session.setMode("sentinel");
		SentinelSpec sentinel = new SentinelSpec();
		sentinel.setNodes(Collections.singletonList("127.0.0.1:26379"));
		session.setSentinel(sentinel);
		EasyRedisSpec spec = new EasyRedisSpec();
		spec.setInstances(new LinkedHashMap<>());
		spec.getInstances().put("session", session);

		Throwable thrown = catchThrowable(() -> SpecConverter.toRegistryConfig(spec));
		assertThat(thrown).isInstanceOf(EasyRedisConfigurationException.class);

		FailureAnalysis analysis = new EasyRedisFailureAnalyzer().analyze(thrown);
		assertThat(analysis).isNotNull();
		assertThat(analysis.getDescription()).contains("ER-CFG-005");
		assertThat(analysis.getAction()).contains("sentinel.master");
		assertThat(analysis.getAction()).contains("docs/configuration/index.md");
	}

	@Test
	void analyzerIsRegisteredInSpringFactories() {
		assertThat(SpringFactoriesLoader.loadFactoryNames(FailureAnalyzer.class,
				EasyRedisFailureAnalyzerTests.class.getClassLoader()))
			.contains("io.github.easyredis.autoconfigure.boot2.EasyRedisFailureAnalyzer");
	}

}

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
package io.github.easyredis.example.migration;

import java.util.List;

import io.github.easyredis.core.ops.KeyTtl;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real standalone Redis migration with both clients on the same endpoint. Docker
 * discovery fails closed through {@link RedisTestEnvironment}.
 *
 * @author Easy Redis contributors
 */
class MigrationExampleIT {

	private RedisTestEnvironment environment;

	private ConfigurableApplicationContext applicationContext;

	@BeforeEach
	void startRedis() {
		this.environment = RedisTestEnvironment.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build());
	}

	@AfterEach
	void closeResources() {
		if (this.applicationContext != null) {
			this.applicationContext.close();
		}
		if (this.environment != null) {
			this.environment.close();
		}
	}

	@Test
	void migratesToJacksonEnvelopeAndRetainsLegacyRollbackSource() {
		RedisEndpoint endpoint = this.environment.getTopology().getSeedEndpoint();
		this.applicationContext = new SpringApplicationBuilder(MigrationApplication.class).run(
				"--easy.redis.nodes=" + endpoint.getHost() + ":" + endpoint.getPort(),
				"--example.migration.legacy.host=" + endpoint.getHost(),
				"--example.migration.legacy.port=" + endpoint.getPort(), "--example.migration.demo.enabled=true");

		MigrationResult result = this.applicationContext.getBean(MigrationDemo.class).getLastResult();
		assertThat(result).isNotNull();
		assertThat(result.runId()).isNotBlank();
		assertThat(result.legacyKey()).contains(result.runId()).endsWith(":legacy");
		assertThat(result.easyRedisKey()).contains(result.runId()).endsWith(":easy");
		assertThat(result.easyRedisKey()).isNotEqualTo(result.legacyKey());
		assertThat(result.legacyValue()).isEqualTo("legacy-value-" + result.runId());
		assertThat(result.migratedValue()).isEqualTo("migrated:" + result.legacyValue());
		assertThat(result.targetValueReadBack()).isEqualTo(result.migratedValue());

		assertThat(result.legacyPttlBeforeMillis()).isPositive();
		assertThat(result.targetTtlState()).isEqualTo(KeyTtl.State.EXPIRING);
		assertThat(result.targetPttlMillis()).isPositive().isLessThanOrEqualTo(result.legacyPttlBeforeMillis());
		assertThat(result.rollbackLegacyValue()).isEqualTo(result.legacyValue());
		assertThat(result.rollbackLegacyPttlMillis()).isPositive().isLessThanOrEqualTo(result.legacyPttlBeforeMillis());

		StringRedisTemplate legacy = this.applicationContext.getBean("legacyStringRedisTemplate",
				StringRedisTemplate.class);
		try {
			assertThat(legacy.opsForValue().get(result.legacyKey())).isEqualTo(result.legacyValue());
			assertThat(legacy.opsForValue().get(result.easyRedisKey())).isEqualTo(
					"{\"v\":1,\"s\":\"jackson\",\"t\":\"java.lang.String\",\"p\":\"" + result.migratedValue() + "\"}");
		}
		finally {
			legacy.delete(List.of(result.legacyKey(), result.easyRedisKey()));
		}
	}

}

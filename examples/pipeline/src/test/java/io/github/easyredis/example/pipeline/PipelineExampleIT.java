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
package io.github.easyredis.example.pipeline;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PipelineResult;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the pipeline example against a real single-node Redis (Testcontainers) and
 * verifies the batch landed: every buffered command succeeded and the written values are
 * readable. Requires Docker; fails closed with an actionable message when Docker is
 * unavailable.
 *
 * @author Easy Redis contributors
 */
class PipelineExampleIT {

	@Test
	void pipelineBatchExecutesAndValuesAreReadable() {
		try (RedisTestEnvironment environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build())) {
			RedisEndpoint endpoint = environment.getTopology().getSeedEndpoint();
			try (ConfigurableApplicationContext context = new SpringApplicationBuilder(PipelineApplication.class)
				.web(WebApplicationType.NONE)
				.properties("spring.main.banner-mode=off",
						"easy.redis.nodes=" + endpoint.getHost() + ":" + endpoint.getPort())
				.run()) {
				PipelineResult result = context.getBean(PipelineDemo.class).getLastResult();
				assertThat(result).isNotNull();
				assertThat(result.size()).isEqualTo(PipelineDemo.BATCH_SIZE + 1);
				assertThat(result.successCount()).isEqualTo(PipelineDemo.BATCH_SIZE + 1);
				assertThat(result.isFullyResolved()).isTrue();
				EasyRedisClient client = context.getBean("easyRedisClient", EasyRedisClient.class);
				assertThat(client.string().get("batch:0", String.class)).isEqualTo("value-0");
				assertThat(client.string().get("batch:counter", Long.class)).isEqualTo(1L);
			}
		}
	}

}

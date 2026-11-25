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

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.spec.EasyRedisSpec;
import io.github.easyredis.core.config.spec.PoolSpec;
import io.github.easyredis.core.config.spec.RedisSpec;
import io.github.easyredis.core.config.spec.SentinelSpec;
import io.github.easyredis.core.config.spec.SpecConverter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for the credential-masked startup summary (ER-143): the summary reports mode,
 * node count, pool and the authentication matrix but never leaks passwords, sentinel
 * passwords or URI credentials.
 */
class StartupSummaryTests {

	@Test
	void summaryReportsMatrixWithoutCredentials() {
		EasyRedisSpec spec = new EasyRedisSpec();
		spec.setMode("standalone");
		spec.setNodes(Arrays.asList("redis://user:top-secret-password@redis.internal:6379", "127.0.0.1:6380"));
		spec.setUsername("svc");
		spec.setPassword("super-secret");
		PoolSpec pool = new PoolSpec();
		pool.setMaxActive(8);
		pool.setMaxIdle(4);
		spec.setPool(pool);
		EasyRedisRegistryConfig config = SpecConverter.toRegistryConfig(spec);

		String line = StartupSummary.describe(config.getInstance("default"), true);

		assertThat(line).contains("mode=standalone", "nodes=2", "pool[max=8", "auth=[user=set,password=set]",
				"(primary)");
		assertThat(line).doesNotContain("super-secret", "top-secret-password", "svc");
	}

	@Test
	void sentinelSummaryMasksSentinelCredentials() {
		RedisSpec session = new RedisSpec();
		session.setMode("sentinel");
		SentinelSpec sentinel = new SentinelSpec();
		sentinel.setMaster("mymaster");
		sentinel.setNodes(Collections.singletonList("127.0.0.1:26379"));
		session.setSentinel(sentinel);
		session.setSentinelPassword("sentinel-secret");
		EasyRedisSpec root = new EasyRedisSpec();
		root.setInstances(new LinkedHashMap<>());
		root.getInstances().put("session", session);
		EasyRedisRegistryConfig config = SpecConverter.toRegistryConfig(root);
		EasyRedisInstanceConfig sessionConfig = config.getInstance("session");

		String line = StartupSummary.describe(sessionConfig, false);

		assertThat(line).contains("mode=sentinel", "sentinelPassword=set");
		assertThat(line).doesNotContain("sentinel-secret");
	}

}

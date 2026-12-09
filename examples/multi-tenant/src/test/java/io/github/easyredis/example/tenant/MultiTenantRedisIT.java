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
package io.github.easyredis.example.tenant;

import java.time.Duration;

import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * Real Redis acceptance for physical key isolation, TTL and explicit async propagation.
 *
 * @author Easy Redis contributors
 */
class MultiTenantRedisIT {

	@Test
	void dynamicPrefixKeepsTenantsSeparateAcrossThreads() throws Exception {
		try (RedisTestEnvironment redis = RedisTestEnvironment.start()) {
			RedisClient raw = RedisClient
				.create(redis.getTopology().getNodes().get(0).getClientEndpoint().toRedisUri(Duration.ofSeconds(5)));
			try (ConfigurableApplicationContext context = application(redis).run(redisArguments(redis));
					StatefulRedisConnection<String, String> connection = raw.connect()) {
				TenantRecordService records = context.getBean(TenantRecordService.class);
				saveBoth(context, records, 11);
				assertPhysicalKeys(connection, 11);
				AsyncTenantRecordService async = context.getBean(AsyncTenantRecordService.class);
				assertThat(async.find(Tenant.ALPHA, 11).get(5, java.util.concurrent.TimeUnit.SECONDS))
					.contains(new TenantRecord(11, "alpha-value"));
				assertThatIllegalStateException().isThrownBy(() -> records.find(11));
			}
			finally {
				raw.shutdown();
			}
		}
	}

	@Test
	void isolatedProfileUsesSeparateNamedClients() throws Exception {
		try (RedisTestEnvironment redis = RedisTestEnvironment.start()) {
			RedisClient raw = RedisClient
				.create(redis.getTopology().getNodes().get(0).getClientEndpoint().toRedisUri(Duration.ofSeconds(5)));
			try (ConfigurableApplicationContext context = application(redis).profiles("instance-isolated")
				.run(redisArguments(redis)); StatefulRedisConnection<String, String> connection = raw.connect()) {
				TenantRecordService records = context.getBean(TenantRecordService.class);
				saveBoth(context, records, 21);
				assertPhysicalKeys(connection, 21);
			}
			finally {
				raw.shutdown();
			}
		}
	}

	private SpringApplicationBuilder application(RedisTestEnvironment redis) {
		return new SpringApplicationBuilder(MultiTenantApplication.class).web(WebApplicationType.NONE)
			.properties("spring.main.banner-mode=off");
	}

	private String[] redisArguments(RedisTestEnvironment redis) {
		String nodes = "--easy.redis.instances.%s.nodes=" + redis.getTopology().getNodes().get(0).getClientEndpoint();
		return new String[] { "--example.multitenant.demo.enabled=false", String.format(nodes, "shared"),
				String.format(nodes, "alpha"), String.format(nodes, "beta") };
	}

	private void saveBoth(ConfigurableApplicationContext context, TenantRecordService records, long id) {
		TenantContext tenants = context.getBean(TenantContext.class);
		for (Tenant tenant : Tenant.values()) {
			try (TenantContext.Scope ignored = tenants.open(tenant)) {
				records.save(id, tenant.id() + "-value");
				assertThat(records.find(id)).contains(new TenantRecord(id, tenant.id() + "-value"));
			}
		}
	}

	private void assertPhysicalKeys(StatefulRedisConnection<String, String> connection, long id) {
		for (Tenant tenant : Tenant.values()) {
			String key = tenant.redisPrefix() + "record:" + id;
			assertThat(connection.sync().get(key)).contains(tenant.id() + "-value");
			assertThat(connection.sync().ttl(key)).isPositive();
		}
	}

}

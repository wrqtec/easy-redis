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

import java.util.concurrent.Executor;

import io.github.easyredis.autoconfigure.boot3.EasyRedisInstance;
import io.github.easyredis.core.key.KeyPrefixStrategy;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Dynamic prefix applies only to the shared client. The isolated profile uses separate
 * fixed-prefix clients instead.
 *
 * @author Easy Redis contributors
 */
@Configuration
public class MultiTenantConfiguration {

	@Bean
	@EasyRedisInstance("shared")
	KeyPrefixStrategy tenantKeyPrefixStrategy(TenantContext tenants) {
		return () -> tenants.required().redisPrefix();
	}

	@Bean(name = "tenantTaskExecutor")
	Executor tenantTaskExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setThreadNamePrefix("tenant-async-");
		executor.setCorePoolSize(2);
		executor.setMaxPoolSize(4);
		executor.setQueueCapacity(100);
		executor.initialize();
		return executor;
	}

}

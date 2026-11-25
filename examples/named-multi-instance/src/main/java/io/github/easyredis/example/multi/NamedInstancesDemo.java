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
package io.github.easyredis.example.multi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.autoconfigure.boot3.EasyRedisInstance;
import io.github.easyredis.core.ops.EasyRedisClient;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Demonstrates named instances: {@code @EasyRedisInstance("cache")} and
 * {@code @EasyRedisInstance("analytics")} inject the two declared clients, while a plain
 * {@link EasyRedisClient} injection resolves the primary instance ({@code cache} here).
 * Each instance writes under its own configured key prefix, so {@code hot} lands in
 * {@code example:cache:hot} and {@code events} in {@code example:analytics:events}.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.multi.demo.enabled", matchIfMissing = true)
public class NamedInstancesDemo implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(NamedInstancesDemo.class);

	private final EasyRedisClient cacheClient;

	private final EasyRedisClient analyticsClient;

	private final EasyRedisClient primaryClient;

	public NamedInstancesDemo(@EasyRedisInstance("cache") EasyRedisClient cacheClient,
			@EasyRedisInstance("analytics") EasyRedisClient analyticsClient, EasyRedisClient primaryClient) {
		this.cacheClient = cacheClient;
		this.analyticsClient = analyticsClient;
		this.primaryClient = primaryClient;
	}

	@Override
	public void run(ApplicationArguments args) {
		this.cacheClient.string().set("hot", "from-cache");
		this.analyticsClient.string().set("events", "from-analytics");
		log.info("named multi-instance demo: primary instance is '{}', cache read '{}', analytics read '{}'",
				this.primaryClient.getInstanceName(), this.cacheClient.string().get("hot", String.class),
				this.analyticsClient.string().get("events", String.class));
	}

}

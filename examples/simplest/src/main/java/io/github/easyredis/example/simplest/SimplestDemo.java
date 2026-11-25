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
package io.github.easyredis.example.simplest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.ops.EasyRedisClient;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Writes one value through the primary {@link EasyRedisClient} and reads it back. The
 * client is materialized lazily — the first command opens the connection, so the
 * application only needs a reachable Redis once this runner executes.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.simplest.demo.enabled", matchIfMissing = true)
public class SimplestDemo implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(SimplestDemo.class);

	private final EasyRedisClient client;

	public SimplestDemo(EasyRedisClient client) {
		this.client = client;
	}

	@Override
	public void run(ApplicationArguments args) {
		this.client.string().set("greeting", "hello easy-redis");
		String readBack = this.client.string().get("greeting", String.class);
		log.info("simplest demo: wrote 'greeting' and read back '{}'", readBack);
	}

}

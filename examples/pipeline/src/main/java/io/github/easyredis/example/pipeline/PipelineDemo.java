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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PipelineResult;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Batches 100 {@code SET} commands and one counter increment in a single callback-style
 * pipeline. The {@link PipelineResult} reports one outcome per buffered command;
 * {@code isFullyResolved()} tells whether every outcome is known — a partially resolved
 * batch must not be replayed blindly.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.pipeline.demo.enabled", matchIfMissing = true)
public class PipelineDemo implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(PipelineDemo.class);

	/**
	 * Number of {@code SET} commands in the demo batch.
	 */
	static final int BATCH_SIZE = 100;

	private final EasyRedisClient client;

	private volatile PipelineResult lastResult;

	public PipelineDemo(EasyRedisClient client) {
		this.client = client;
	}

	@Override
	public void run(ApplicationArguments args) {
		PipelineResult result = this.client.pipeline((commands) -> {
			for (int i = 0; i < BATCH_SIZE; i++) {
				commands.set("batch:" + i, "value-" + i);
			}
			commands.increment("batch:counter");
		});
		this.lastResult = result;
		log.info("pipeline demo: {} commands in one round trip, {} succeeded, fullyResolved={}", result.size(),
				result.successCount(), result.isFullyResolved());
	}

	/**
	 * The result of the demo pipeline run, or {@code null} before it ran.
	 * @return the last pipeline result
	 */
	public PipelineResult getLastResult() {
		return this.lastResult;
	}

}

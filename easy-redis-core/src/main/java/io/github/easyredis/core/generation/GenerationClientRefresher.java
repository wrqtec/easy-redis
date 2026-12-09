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
package io.github.easyredis.core.generation;

import java.util.Objects;
import java.util.function.Function;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.EasyRedisInstanceRefresher;

/**
 * Rebuilds a physical client for every accepted configuration snapshot and publishes it
 * through a stable generation-routing facade. The generation manager validates and closes
 * rejected candidates; rollback builds a fresh client from the previous immutable
 * snapshot.
 */
public final class GenerationClientRefresher implements EasyRedisInstanceRefresher {

	private final GenerationRoutingClient client;

	private final Function<EasyRedisInstanceConfig, EasyRedisClient> clientFactory;

	public GenerationClientRefresher(GenerationRoutingClient client,
			Function<EasyRedisInstanceConfig, EasyRedisClient> clientFactory) {
		this.client = Objects.requireNonNull(client, "client must not be null");
		this.clientFactory = Objects.requireNonNull(clientFactory, "clientFactory must not be null");
	}

	@Override
	public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
		this.client.publish(this.clientFactory.apply(candidate));
	}

	@Override
	public void rollback(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
		this.client.publish(this.clientFactory.apply(previous));
	}

}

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

import io.github.easyredis.core.health.RedisHealth;
import io.github.easyredis.core.health.RedisHealthStatus;
import io.github.easyredis.core.ops.EasyRedisClient;

/** Validates a newly built client before it receives traffic. */
@FunctionalInterface
public interface GenerationReadiness {

	void validate(EasyRedisClient client);

	static GenerationReadiness requireUp() {
		return client -> {
			RedisHealth health = client.healthChecker().check();
			if (health == null || health.getStatus() != RedisHealthStatus.UP) {
				throw new GenerationNotReadyException("new Redis generation is not UP");
			}
		};
	}

}

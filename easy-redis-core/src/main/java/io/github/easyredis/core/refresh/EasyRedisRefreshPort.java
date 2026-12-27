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
package io.github.easyredis.core.refresh;

import java.util.function.Supplier;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.instance.InstanceRegistry;

/**
 * Administrative port for whitelisted runtime parameter updates. Implementations bind a
 * complete candidate and never mutate the published registry in place.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisRefreshPort {

	/**
	 * Re-read the implementation's configuration source, validate and publish one
	 * candidate.
	 * @return ordered result event
	 */
	EasyRedisRefreshResult refresh();

	/**
	 * Re-read, validate and publish one candidate configuration.
	 * @param configurationSource complete configuration source; invoked once per attempt
	 * @return ordered result event
	 */
	EasyRedisRefreshResult refresh(Supplier<EasyRedisRegistryConfig> configurationSource);

	/**
	 * Refresh from an already-bound immutable candidate.
	 * @param candidate complete candidate
	 * @return ordered result event
	 */
	default EasyRedisRefreshResult refresh(EasyRedisRegistryConfig candidate) {
		return refresh(() -> candidate);
	}

	/**
	 * @return the currently published immutable registry
	 */
	InstanceRegistry getInstanceRegistry();

	/**
	 * @return the currently published immutable configuration
	 */
	EasyRedisRegistryConfig getRegistryConfig();

}

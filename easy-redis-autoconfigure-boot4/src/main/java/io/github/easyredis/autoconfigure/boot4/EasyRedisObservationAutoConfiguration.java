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
package io.github.easyredis.autoconfigure.boot4;

import io.micrometer.observation.ObservationRegistry;

import io.github.easyredis.core.observability.EasyRedisObservation;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * Boot 4 observation auto-configuration. It is completely inactive without the optional
 * Micrometer Observation API or an application {@link ObservationRegistry}. Micrometer
 * Tracing is discovered through the registry's handlers, so both Brave and other
 * supported tracers work without a hard dependency in easy-redis.
 *
 * @author Easy Redis contributors
 */
@AutoConfiguration(after = EasyRedisAutoConfiguration.class,
		afterName = "org.springframework.boot.micrometer.observation.autoconfigure.ObservationAutoConfiguration")
@Conditional(SupportedSpringBootVersionCondition.class)
@ConditionalOnClass({ ObservationRegistry.class, EasyRedisObservation.class })
public class EasyRedisObservationAutoConfiguration {

	/**
	 * Bind all command executions to the application's observation registry. A
	 * user-provided {@link EasyRedisObservation} takes precedence over this built-in
	 * adapter.
	 * @param registry application observation registry
	 * @return the Micrometer-backed observation facade
	 */
	@Bean
	@ConditionalOnBean(ObservationRegistry.class)
	@ConditionalOnMissingBean(EasyRedisObservation.class)
	MicrometerEasyRedisObservation easyRedisObservation(ObservationRegistry registry) {
		return new MicrometerEasyRedisObservation(registry);
	}

}

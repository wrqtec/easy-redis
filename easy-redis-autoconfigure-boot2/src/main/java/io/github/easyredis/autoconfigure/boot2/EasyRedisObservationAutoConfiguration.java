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

import brave.Tracer;

import io.github.easyredis.core.observability.EasyRedisObservation;

import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Boot 2 Brave auto-configuration. Without the optional Brave API or an application
 * {@link Tracer}, no observation bean is registered and the core no-op facade is used.
 *
 * @author Easy Redis contributors
 */
@Configuration(proxyBeanMethods = false)
@AutoConfigureAfter(name = "org.springframework.boot.actuate.autoconfigure.trace.brave.BraveAutoConfiguration")
@ConditionalOnClass({ Tracer.class, EasyRedisObservation.class })
public class EasyRedisObservationAutoConfiguration {

	/**
	 * Bind all command executions to the application's Brave tracer. A user-provided
	 * {@link EasyRedisObservation} takes precedence over this built-in adapter.
	 * @param tracer application Brave tracer
	 * @return the Brave-backed observation facade
	 */
	@Bean
	@ConditionalOnBean(Tracer.class)
	@ConditionalOnMissingBean(EasyRedisObservation.class)
	BraveEasyRedisObservation easyRedisObservation(Tracer tracer) {
		return new BraveEasyRedisObservation(tracer);
	}

}

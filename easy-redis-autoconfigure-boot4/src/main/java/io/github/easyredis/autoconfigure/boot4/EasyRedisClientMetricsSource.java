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

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.monitor.ClientMetricReading;
import io.github.easyredis.monitor.ClientMetricsSource;
import io.github.easyredis.monitor.MicrometerClientMetricsSource;
import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.beans.factory.BeanFactory;

/** Resolves the logical client lazily, only when the monitor polls its read-only view. */
final class EasyRedisClientMetricsSource implements ClientMetricsSource {

	private final MeterRegistry registry;

	private final String instanceName;

	private final BeanFactory beanFactory;

	EasyRedisClientMetricsSource(MeterRegistry registry, String instanceName, BeanFactory beanFactory) {
		this.registry = registry;
		this.instanceName = instanceName;
		this.beanFactory = beanFactory;
	}

	@Override
	public String getInstanceName() {
		return this.instanceName;
	}

	@Override
	public ClientMetricReading read() {
		EasyRedisClient client = this.beanFactory.getBean(EasyRedisClientRegistrar.clientBeanName(this.instanceName),
				EasyRedisClient.class);
		return new MicrometerClientMetricsSource(this.registry, this.instanceName, client.hotKeys()).read();
	}

}

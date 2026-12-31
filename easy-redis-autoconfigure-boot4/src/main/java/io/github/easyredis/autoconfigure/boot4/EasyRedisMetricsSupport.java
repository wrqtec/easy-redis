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

import io.micrometer.core.instrument.MeterRegistry;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.metrics.MicrometerEasyRedisMetrics;
import org.springframework.beans.factory.ListableBeanFactory;

/**
 * Builds the default per-instance {@link EasyRedisMetrics} adapter without coupling
 * client construction to the optional Micrometer classes (ER-544). Isolated in its own
 * class so callers never link {@link MeterRegistry} unless Micrometer is on the
 * classpath.
 *
 * @author Easy Redis contributors
 */
final class EasyRedisMetricsSupport {

	private EasyRedisMetricsSupport() {
	}

	/**
	 * Create a per-instance Micrometer binding or the no-op binding when disabled or no
	 * unique {@link MeterRegistry} bean exists.
	 * @param beanFactory application bean factory
	 * @param instanceName logical instance name
	 * @param settings metrics settings
	 * @return the metrics binding, never {@code null}
	 */
	static EasyRedisMetrics defaultMetrics(ListableBeanFactory beanFactory, String instanceName,
			MetricsSettings settings) {
		if (settings != null && !settings.isEnabled()) {
			return EasyRedisMetrics.noop();
		}
		MeterRegistry registry = beanFactory.getBeanProvider(MeterRegistry.class).getIfUnique();
		if (registry == null) {
			return EasyRedisMetrics.noop();
		}
		return new MicrometerEasyRedisMetrics(registry, instanceName, settings);
	}

}

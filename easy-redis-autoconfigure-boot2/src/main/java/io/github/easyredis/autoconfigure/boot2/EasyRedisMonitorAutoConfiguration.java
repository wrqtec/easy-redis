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

import io.github.easyredis.monitor.MonitorAccessSettings;

import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(MonitorAccessSettings.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "easy.redis.monitor", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(EasyRedisMonitorProperties.class)
public class EasyRedisMonitorAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	MonitorAccessSettings easyRedisMonitorAccessSettings(EasyRedisMonitorProperties properties) {
		requireClass("org.springframework.web.servlet.DispatcherServlet", "spring-webmvc");
		requireClass("org.springframework.security.web.SecurityFilterChain",
				"spring-security-config and spring-security-web");
		if (!StringUtils.hasText(properties.getRequiredRole())) {
			throw new IllegalStateException(
					"easy.redis.monitor.required-role must be configured when monitoring is enabled");
		}
		return MonitorAccessSettings.of(properties.getRequiredRole());
	}

	private static void requireClass(String className, String artifact) {
		if (!ClassUtils.isPresent(className, Thread.currentThread().getContextClassLoader())) {
			throw new IllegalStateException("easy.redis.monitor.enabled=true requires " + artifact);
		}
	}

}

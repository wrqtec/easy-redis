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

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.monitor.ClientMetricsMonitor;
import io.github.easyredis.monitor.MonitorAccessSettings;
import io.github.easyredis.monitor.ServerMonitorGroup;
import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@AutoConfigureAfter(SecurityAutoConfiguration.class)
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

	@Bean(destroyMethod = "close")
	@ConditionalOnMissingBean
	ClientMetricsMonitor easyRedisClientMetricsMonitor(EasyRedisMonitorProperties properties,
			ObjectProvider<MeterRegistry> registry, ObjectProvider<EasyRedisRegistryConfig> instances,
			BeanFactory beanFactory) {
		ClientMetricsMonitor monitor = ClientMetricsMonitor.create(properties.toClientMetricsSettings());
		MeterRegistry meters = registry.getIfAvailable();
		EasyRedisRegistryConfig registryConfig = instances.getIfAvailable();
		if (meters != null && registryConfig != null) {
			for (String instanceName : registryConfig.getInstances().keySet()) {
				monitor.register(new EasyRedisClientMetricsSource(meters, instanceName, beanFactory));
			}
		}
		monitor.start();
		return monitor;
	}

	@Bean(destroyMethod = "close")
	@ConditionalOnMissingBean
	ServerMonitorGroup easyRedisServerMonitorGroup(EasyRedisMonitorProperties properties) {
		ServerMonitorGroup group = ServerMonitorGroup.create(properties.toCollectionSettings());
		group.start();
		return group;
	}

	@Bean
	@ConditionalOnMissingBean
	EasyRedisMonitorController easyRedisMonitorController(ServerMonitorGroup servers, ClientMetricsMonitor clients,
			EasyRedisMonitorProperties properties) {
		return new EasyRedisMonitorController(servers, clients, properties);
	}

	@Bean
	@Order(1)
	@ConditionalOnBean(HttpSecurity.class)
	@ConditionalOnMissingBean(name = "easyRedisMonitorSecurityFilterChain")
	SecurityFilterChain easyRedisMonitorSecurityFilterChain(HttpSecurity http, MonitorAccessSettings access)
			throws Exception {
		http.requestMatchers()
			.antMatchers("/easy-redis/monitor/**")
			.and()
			.authorizeRequests((requests) -> requests.anyRequest().hasRole(access.getRequiredRole()))
			.httpBasic(Customizer.withDefaults())
			.sessionManagement((session) -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.headers((headers) -> {
				headers.contentSecurityPolicy("default-src 'self'; script-src 'self'; "
						+ "style-src 'self'; connect-src 'self'; object-src 'none'; frame-ancestors 'none'");
				headers.withObjectPostProcessor(new ObjectPostProcessor<HeaderWriterFilter>() {
					@Override
					public <O extends HeaderWriterFilter> O postProcess(O filter) {
						filter.setShouldWriteHeadersEagerly(true);
						return filter;
					}
				});
			});
		return http.build();
	}

	@Configuration(proxyBeanMethods = false)
	static class Resources implements WebMvcConfigurer {

		@Bean
		EasyRedisMonitorPageController easyRedisMonitorPageController() {
			return new EasyRedisMonitorPageController();
		}

		@Override
		public void addResourceHandlers(ResourceHandlerRegistry registry) {
			registry.addResourceHandler("/easy-redis/monitor", "/easy-redis/monitor/")
				.addResourceLocations("classpath:/easy-redis-monitor/index.html");
			registry.addResourceHandler("/easy-redis/monitor/static/**")
				.addResourceLocations("classpath:/easy-redis-monitor/static/");
		}

	}

	private static void requireClass(String className, String artifact) {
		if (!ClassUtils.isPresent(className, Thread.currentThread().getContextClassLoader())) {
			throw new IllegalStateException("easy.redis.monitor.enabled=true requires " + artifact);
		}
	}

}

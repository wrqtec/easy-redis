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

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.Advised;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.beans.factory.config.BeanDefinition;

import io.github.easyredis.cache.CacheGetOptions;
import io.github.easyredis.cache.CacheGetResult;
import io.github.easyredis.cache.CacheLoadResult;
import io.github.easyredis.cache.CacheLoader;
import io.github.easyredis.cache.CacheSource;
import io.github.easyredis.cache.CacheUsageException;
import io.github.easyredis.cache.EasyCacheable;
import io.github.easyredis.cache.MultiLevelCache;
import io.github.easyredis.cache.VersionExtractor;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Spring proxy tests for @EasyCacheable, including version extraction. */
class EasyCacheableAspectTests {

	@Test
	void spelVersionAndResultExtractorAreAppliedOncePerLoad() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			assertThat(service.versioned(1, 3)).isEqualTo("value-3");
			assertThat(service.versioned(1, 3)).isEqualTo("value-3");
			assertThat(target(service).versionedCalls).isEqualTo(1);
			assertThat(service.extractor(2).value).isEqualTo("extracted");
			assertThat(service.extractor(2).value).isEqualTo("extracted");
			assertThat(target(service).extractorCalls).isEqualTo(1);
			assertThat(target(service).extractorCalls()).isEqualTo(1);
			EasyCacheableAdvisor advisor = context.getBean(EasyCacheableAdvisor.class);
			assertThat(advisor.getOrder()).isEqualTo(-500);
		}
	}

	@Test
	void ordinaryModeAndUnknownInstanceRemainExplicit() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			assertThat(service.ordinary(1)).isNull();
			assertThat(service.ordinary(1)).isNull();
			assertThat(target(service).ordinaryCalls).isEqualTo(1);
			assertThatThrownBy(() -> service.unknown()).isInstanceOf(CacheUsageException.class)
				.hasMessageContaining("unknown cache instance");
		}
	}

	private static AnnotationConfigApplicationContext openContext() {
		AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
		context.register(AspectConfiguration.class);
		new EasyCacheableAutoProxyRegistrar().postProcessBeanDefinitionRegistry(context);
		context.refresh();
		return context;
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(EasyRedisCacheProperties.class)
	static class AspectConfiguration {

		@Bean
		EasyRedisRegistryConfig easyRedisRegistryConfig() {
			return EasyRedisRegistryConfig
				.of(Arrays.asList(EasyRedisInstanceConfig.builder("default", RedisMode.STANDALONE)
					.nodes(Arrays.asList(RedisNodeAddress.of("127.0.0.1", 6379)))
					.build()), "default");
		}

		@Bean(name = "default")
		EasyRedisClient defaultClient() {
			return (EasyRedisClient) java.lang.reflect.Proxy.newProxyInstance(EasyRedisClient.class.getClassLoader(),
					new Class<?>[] { EasyRedisClient.class }, (proxy, method, args) -> {
						if ("getInstanceName".equals(method.getName())) {
							return "default";
						}
						if ("close".equals(method.getName())) {
							return null;
						}
						throw new UnsupportedOperationException(method.getName());
					});
		}

		@Bean
		EasyRedisSerializer textSerializer() {
			return new EasyRedisSerializer() {
				@Override
				public String serializerId() {
					return "text";
				}

				@Override
				public byte[] serialize(Object value) {
					return value.toString().getBytes(StandardCharsets.UTF_8);
				}

				@Override
				@SuppressWarnings("unchecked")
				public <T> T deserialize(byte[] bytes, Type type) {
					return (T) new String(bytes, StandardCharsets.UTF_8);
				}
			};
		}

		@Bean
		EasyCacheableInterceptor easyCacheableInterceptor(EasyRedisRegistryConfig config,
				EasyRedisCacheProperties properties) {
			return new EasyCacheableInterceptor(config, properties,
					(client, name, loader, returnType, serializer) -> new InMemoryCache(loader));
		}

		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		EasyCacheableAdvisor easyCacheableAdvisor(EasyCacheableInterceptor interceptor,
				EasyRedisCacheProperties properties) {
			return new EasyCacheableAdvisor(interceptor, properties.getAspectOrder());
		}

		@Bean
		VersionExtractor resultVersion(BusinessService service) {
			return value -> {
				target(service).extractorCalls++;
				return ((VersionedValue) value).version;
			};
		}

		@Bean
		BusinessService businessService() {
			return new BusinessService();
		}

	}

	static class BusinessService {

		int versionedCalls;

		int extractorCalls;

		int ordinaryCalls;

		@EasyCacheable(value = "'orders'", key = "#id", version = "#version")
		public String versioned(long id, long version) {
			this.versionedCalls++;
			return "value-" + version;
		}

		@EasyCacheable(value = "'extractor'", key = "#id", versionExtractor = "resultVersion")
		public VersionedValue extractor(long id) {
			return new VersionedValue("extracted", 7);
		}

		@EasyCacheable(value = "'ordinary'", key = "#id", allowStale = true, staleIfError = true)
		public String ordinary(long id) {
			this.ordinaryCalls++;
			return null;
		}

		@EasyCacheable(value = "'unknown'", key = "'key'", instance = "missing")
		public String unknown() {
			throw new AssertionError("must not execute");
		}

		public int extractorCalls() {
			return this.extractorCalls;
		}

	}

	static final class VersionedValue {

		private final String value;

		private final long version;

		VersionedValue(String value, long version) {
			this.value = value;
			this.version = version;
		}

	}

	private static final class InMemoryCache implements MultiLevelCache<Object, Object> {

		private final CacheLoader<Object, Object> loader;

		private final Map<Object, CacheGetResult<Object>> values = new HashMap<>();

		private long version;

		private InMemoryCache(CacheLoader<Object, Object> loader) {
			this.loader = loader;
		}

		@Override
		public synchronized CacheGetResult<Object> get(Object key) {
			return get(key, CacheGetOptions.defaults());
		}

		@Override
		public synchronized CacheGetResult<Object> get(Object key, CacheGetOptions options) {
			CacheGetResult<Object> current = this.values.get(key);
			if (current != null) {
				return current;
			}
			try {
				CacheLoadResult<Object> loaded = this.loader.load(key);
				if (!loaded.isFound()) {
					return CacheGetResult.miss();
				}
				long next = ++this.version;
				CacheGetResult<Object> result = CacheGetResult.found(loaded.getValue(), loaded.isNullValue(), next,
						CacheSource.LOADER, false, null);
				this.values.put(key, result);
				return result;
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}

		@Override
		public synchronized long put(Object key, Object value) {
			return put(key, value, 0);
		}

		@Override
		public synchronized long put(Object key, Object value, long dataVersion) {
			long next = ++this.version;
			this.values.put(key, CacheGetResult.found(value, value == null, next, CacheSource.LOCAL, false, null));
			return next;
		}

		@Override
		public synchronized long invalidate(Object key) {
			return put(key, null);
		}

		@Override
		public synchronized long getVersion(Object key) {
			CacheGetResult<Object> result = this.values.get(key);
			return result == null ? 0 : result.getVersion();
		}

		@Override
		public String getInstanceName() {
			return "default";
		}

		@Override
		public void close() {
			this.values.clear();
		}

	}

	@SuppressWarnings("unchecked")
	private static <T> T target(T proxy) {
		try {
			return (T) ((Advised) proxy).getTargetSource().getTarget();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

}

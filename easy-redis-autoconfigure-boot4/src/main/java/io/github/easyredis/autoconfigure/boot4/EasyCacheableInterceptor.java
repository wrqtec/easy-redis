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

import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.expression.BeanFactoryResolver;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.util.ReflectionUtils;
import org.springframework.util.StringUtils;

import io.github.easyredis.cache.CacheGetOptions;
import io.github.easyredis.cache.CacheGetResult;
import io.github.easyredis.cache.CacheLoadResult;
import io.github.easyredis.cache.CacheLoader;
import io.github.easyredis.cache.CacheSettings;
import io.github.easyredis.cache.CacheUsageException;
import io.github.easyredis.cache.EasyCacheable;
import io.github.easyredis.cache.MultiLevelCache;
import io.github.easyredis.cache.MultiLevelCaches;
import io.github.easyredis.cache.VersionExtractor;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/** Spring AOP adapter for {@link EasyCacheable}. */
final class EasyCacheableInterceptor implements MethodInterceptor, BeanFactoryAware, DisposableBean {

	private static final DefaultParameterNameDiscoverer PARAMETER_NAMES = new DefaultParameterNameDiscoverer();

	private final EasyRedisRegistryConfig config;

	private final EasyRedisCacheProperties properties;

	private final ExpressionParser parser = new SpelExpressionParser();

	private final ConcurrentMap<String, MultiLevelCache<Object, Object>> caches = new ConcurrentHashMap<>();

	private ConfigurableListableBeanFactory beanFactory;

	private final CacheFactory cacheFactory;

	EasyCacheableInterceptor(EasyRedisRegistryConfig config, EasyRedisCacheProperties properties) {
		this(config, properties,
				(client, name, loader, returnType, serializer) -> MultiLevelCaches.builder(client, name, loader)
					.serializer(serializer)
					.keyEncoder(key -> key.toString())
					.valueType(returnType)
					.settings(CacheSettings.defaults())
					.build());
	}

	EasyCacheableInterceptor(EasyRedisRegistryConfig config, EasyRedisCacheProperties properties,
			CacheFactory cacheFactory) {
		this.config = Objects.requireNonNull(config, "config must not be null");
		this.properties = Objects.requireNonNull(properties, "properties must not be null");
		this.cacheFactory = Objects.requireNonNull(cacheFactory, "cacheFactory must not be null");
	}

	@Override
	public void setBeanFactory(BeanFactory beanFactory) {
		this.beanFactory = (ConfigurableListableBeanFactory) beanFactory;
	}

	@Override
	public Object invoke(MethodInvocation invocation) throws Throwable {
		EasyCacheable annotation = findAnnotation(invocation);
		if (annotation == null) {
			return invocation.proceed();
		}
		EvaluationContext evaluation = evaluationContext(invocation);
		String name = evaluateRequired(annotation.value(), evaluation, "cache name");
		String key = evaluateRequired(annotation.key(), evaluation, "cache key");
		String selectedInstance = resolveInstance(annotation);
		if (!this.config.getInstances().containsKey(selectedInstance)) {
			throw new CacheUsageException("unknown cache instance: " + selectedInstance);
		}
		MultiLevelCache<Object, Object> cache = this.caches.computeIfAbsent(selectedInstance + "\n" + name,
				ignored -> createCache(selectedInstance, name, invocation, annotation, evaluation));
		CacheGetOptions options = CacheGetOptions.builder()
			.allowStale(annotation.allowStale())
			.staleIfError(annotation.staleIfError())
			.build();
		CacheGetResult<Object> result = cache.get(key, options);
		return result.getValue();
	}

	private String resolveInstance(EasyCacheable annotation) {
		if (StringUtils.hasText(annotation.instance())) {
			return annotation.instance().trim();
		}
		if (StringUtils.hasText(this.properties.getInstance())) {
			return this.properties.getInstance().trim();
		}
		return this.config.getPrimaryName();
	}

	private MultiLevelCache<Object, Object> createCache(String instance, String name, MethodInvocation invocation,
			EasyCacheable annotation, EvaluationContext evaluation) {
		EasyRedisClient client = this.beanFactory.getBean(instance, EasyRedisClient.class);
		EasyRedisSerializer serializer = serializer(instance);
		Long argumentVersion = versionFromArguments(annotation, evaluation);
		VersionExtractor extractor = versionExtractor(annotation);
		Method method = invocation.getMethod();
		Type returnType = ResolvableType.forMethodReturnType(method, invocation.getThis().getClass()).getType();
		CacheLoader<Object, Object> loader = key -> {
			Object value = invokeTarget(invocation);
			long version = argumentVersion != null ? argumentVersion : extractor == null ? 0 : extractor.version(value);
			if (version < 0) {
				throw new CacheUsageException("extracted cache data version must not be negative");
			}
			if (value == null) {
				return CacheLoadResult.nullValue(version);
			}
			return CacheLoadResult.of(value, version);
		};
		return this.cacheFactory.create(client, name, loader, returnType, serializer);
	}

	interface CacheFactory {

		MultiLevelCache<Object, Object> create(EasyRedisClient client, String name, CacheLoader<Object, Object> loader,
				Type returnType, EasyRedisSerializer serializer);

	}

	private CacheSettings settings() {
		return CacheSettings.defaults();
	}

	private Long versionFromArguments(EasyCacheable annotation, EvaluationContext evaluation) {
		if (!StringUtils.hasText(annotation.version())) {
			return null;
		}
		if (StringUtils.hasText(annotation.versionExtractor())) {
			throw new CacheUsageException("version and versionExtractor are mutually exclusive");
		}
		Object value = this.parser.parseExpression(annotation.version()).getValue(evaluation);
		if (value instanceof Number) {
			long version = ((Number) value).longValue();
			if (version < 0) {
				throw new CacheUsageException("cache data version must not be negative");
			}
			return version;
		}
		if (value != null) {
			try {
				return Long.parseLong(value.toString());
			}
			catch (NumberFormatException ex) {
				throw new CacheUsageException("cache data version must be numeric", ex);
			}
		}
		throw new CacheUsageException("cache version expression returned null");
	}

	private VersionExtractor versionExtractor(EasyCacheable annotation) {
		if (!StringUtils.hasText(annotation.versionExtractor())) {
			return null;
		}
		return this.beanFactory.getBean(annotation.versionExtractor().trim(), VersionExtractor.class);
	}

	private Object invokeTarget(MethodInvocation invocation) {
		try {
			Method method = invocation.getMethod();
			if (!method.isAccessible()) {
				ReflectionUtils.makeAccessible(method);
			}
			return method.invoke(invocation.getThis(), invocation.getArguments());
		}
		catch (java.lang.reflect.InvocationTargetException ex) {
			Throwable cause = ex.getCause();
			if (cause instanceof RuntimeException) {
				throw (RuntimeException) cause;
			}
			if (cause instanceof Error) {
				throw (Error) cause;
			}
			throw new CacheUsageException("cached business method failed", cause);
		}
		catch (Exception ex) {
			throw new CacheUsageException("cannot invoke cached business method", ex);
		}
	}

	private EasyRedisSerializer serializer(String instanceName) {
		try {
			return InstanceSpiResolver.resolve(this.beanFactory, EasyRedisSerializer.class, instanceName,
					EasyRedisJacksonConfiguration.DEFAULT_SERIALIZER_BEAN_NAME, () -> null);
		}
		catch (RuntimeException failure) {
			Map<String, EasyRedisSerializer> globals = this.beanFactory.getBeansOfType(EasyRedisSerializer.class);
			if (globals.size() != 1) {
				throw failure;
			}
			return globals.values().iterator().next();
		}
	}

	private EvaluationContext evaluationContext(MethodInvocation invocation) {
		MethodBasedEvaluationContext context = new MethodBasedEvaluationContext(invocation.getThis(),
				invocation.getMethod(), invocation.getArguments(), PARAMETER_NAMES);
		context.setBeanResolver(new BeanFactoryResolver(this.beanFactory));
		return context;
	}

	private String evaluateRequired(String expression, EvaluationContext context, String label) {
		if (!StringUtils.hasText(expression)) {
			throw new CacheUsageException(label + " must not be blank");
		}
		String value = this.parser.parseExpression(expression).getValue(context, String.class);
		if (!StringUtils.hasText(value)) {
			throw new CacheUsageException(label + " must not evaluate to blank");
		}
		return value;
	}

	private static EasyCacheable findAnnotation(MethodInvocation invocation) {
		Method method = invocation.getMethod();
		EasyCacheable annotation = AnnotatedElementUtils.findMergedAnnotation(method, EasyCacheable.class);
		if (annotation == null && invocation.getThis() != null) {
			Method specific = org.springframework.util.ClassUtils.getMostSpecificMethod(method,
					invocation.getThis().getClass());
			annotation = AnnotatedElementUtils.findMergedAnnotation(specific, EasyCacheable.class);
		}
		return annotation;
	}

	@Override
	public void destroy() {
		this.caches.values().forEach(MultiLevelCache::close);
		this.caches.clear();
	}

}

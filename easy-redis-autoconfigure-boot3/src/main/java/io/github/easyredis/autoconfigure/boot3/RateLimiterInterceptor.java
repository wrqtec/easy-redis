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
package io.github.easyredis.autoconfigure.boot3;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.key.KeyMasker;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.ratelimit.EasyRedisRateLimitException;
import io.github.easyredis.ratelimit.EasyRedisRateLimiter;
import io.github.easyredis.ratelimit.EasyRedisRateLimiters;
import io.github.easyredis.ratelimit.RateLimitAlgorithm;
import io.github.easyredis.ratelimit.RateLimitDecision;
import io.github.easyredis.ratelimit.RateLimitDurations;
import io.github.easyredis.ratelimit.RateLimitErrorCode;
import io.github.easyredis.ratelimit.RateLimitEventListener;
import io.github.easyredis.ratelimit.RateLimitRejectContext;
import io.github.easyredis.ratelimit.RateLimitRejectHandler;
import io.github.easyredis.ratelimit.RateLimitRule;
import io.github.easyredis.ratelimit.RateLimitSettings;
import io.github.easyredis.ratelimit.RateLimiter;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.expression.BeanFactoryResolver;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

/**
 * Spring AOP implementation of {@link RateLimiter} with per-instance lazy managers.
 */
final class RateLimiterInterceptor implements MethodInterceptor, BeanFactoryAware, DisposableBean {

	private static final Log logger = LogFactory.getLog(RateLimiterInterceptor.class);

	private final SpelExpressionParser parser = new SpelExpressionParser();

	private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();

	private final ConcurrentMap<Method, MethodRateLimitMetadata> metadataCache = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, Expression> expressionCache = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, EasyRedisRateLimiter> managers = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, EasyRedisClient> clients = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, RateLimitEventListener> listeners = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, RateLimitRejectHandler> rejectHandlers = new ConcurrentHashMap<>();

	private ListableBeanFactory beanFactory;

	@Override
	public void setBeanFactory(BeanFactory beanFactory) {
		if (!(beanFactory instanceof ListableBeanFactory)) {
			throw new IllegalStateException(
					"RateLimiterInterceptor requires a ListableBeanFactory, got " + beanFactory);
		}
		this.beanFactory = (ListableBeanFactory) beanFactory;
	}

	@Override
	public Object invoke(MethodInvocation invocation) throws Throwable {
		Method method = ClassUtils.getMostSpecificMethod(invocation.getMethod(), invocation.getThis().getClass());
		MethodRateLimitMetadata metadata = this.metadataCache.computeIfAbsent(method,
				(key) -> resolveMetadata(key, invocation.getMethod()));
		if (metadata == null) {
			return invocation.proceed();
		}
		String instanceName = resolveInstanceName(metadata);
		String key = evaluateKey(metadata, method, invocation);
		EasyRedisRateLimiter manager = this.managers.computeIfAbsent(instanceName, this::createManager);
		RateLimitDecision decision;
		try {
			decision = manager.tryAcquire(key, metadata.rule);
		}
		catch (RuntimeException ex) {
			return onOperationalFailure(metadata, instanceName, key, method, invocation, ex);
		}
		if (!decision.isAllowed()) {
			RateLimitRejectHandler handler = this.rejectHandlers.computeIfAbsent(instanceName,
					(name) -> InstanceSpiResolver.resolve(this.beanFactory, RateLimitRejectHandler.class, name,
							RateLimitRejectHandler::throwing));
			return handler.handle(new RateLimitRejectContext(instanceName, key, decision, method,
					invocation.getArguments(), invocation.getThis()));
		}
		return invocation.proceed();
	}

	private MethodRateLimitMetadata resolveMetadata(Method mostSpecific, Method interfaceMethod) {
		RateLimiter annotation = AnnotatedElementUtils.findMergedAnnotation(mostSpecific, RateLimiter.class);
		if (annotation == null) {
			annotation = AnnotatedElementUtils.findMergedAnnotation(interfaceMethod, RateLimiter.class);
		}
		if (annotation == null) {
			return null;
		}
		Duration per = RateLimitDurations.parse(annotation.per(), "@RateLimiter per");
		RateLimitRule rule = (annotation.algorithm() == RateLimitAlgorithm.TOKEN_BUCKET)
				? RateLimitRule.tokenBucket(annotation.capacity(), annotation.rate(), per)
				: RateLimitRule.slidingWindow(annotation.capacity(), per);
		rule = rule.withCost(annotation.cost()).withGeneration(annotation.generation());
		return new MethodRateLimitMetadata(annotation, rule);
	}

	private String resolveInstanceName(MethodRateLimitMetadata metadata) {
		String configured = metadata.annotation.instance().trim();
		if (!configured.isEmpty()) {
			return configured;
		}
		String primary = this.beanFactory.getBean(EasyRedisRegistryConfig.class).getPrimaryName();
		if (primary == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_NO_PRIMARY,
					"@RateLimiter without instance() requires a resolvable primary instance, but none is configured");
		}
		return primary;
	}

	private String evaluateKey(MethodRateLimitMetadata metadata, Method method, MethodInvocation invocation) {
		Expression expression = this.expressionCache.computeIfAbsent(metadata.annotation.key(),
				this.parser::parseExpression);
		StandardEvaluationContext context = new StandardEvaluationContext();
		context.setBeanResolver(new BeanFactoryResolver(this.beanFactory));
		context.setVariable("method", method);
		context.setVariable("target", invocation.getThis());
		Object[] arguments = invocation.getArguments();
		context.setVariable("args", arguments);
		String[] names = this.parameterNameDiscoverer.getParameterNames(method);
		for (int i = 0; i < arguments.length; i++) {
			context.setVariable("p" + i, arguments[i]);
			context.setVariable("a" + i, arguments[i]);
			if (names != null) {
				context.setVariable(names[i], arguments[i]);
			}
		}
		Object value = expression.getValue(context);
		if (!(value instanceof CharSequence) || !StringUtils.hasText(value.toString())) {
			throw new io.github.easyredis.ratelimit.RateLimitUsageException("@RateLimiter key expression '"
					+ metadata.annotation.key() + "' on " + method + " must evaluate to a non-blank String");
		}
		return value.toString();
	}

	private Object onOperationalFailure(MethodRateLimitMetadata metadata, String instanceName, String key,
			Method method, MethodInvocation invocation, RuntimeException failure) throws Throwable {
		if (failure instanceof io.github.easyredis.ratelimit.RateLimitUsageException
				|| (failure instanceof EasyRedisRateLimitException && (((EasyRedisRateLimitException) failure)
					.getErrorCode() == RateLimitErrorCode.WINDOW_BUDGET_EXCEEDED
						|| ((EasyRedisRateLimitException) failure)
							.getErrorCode() == RateLimitErrorCode.RATE_LIMIT_MANAGER_CLOSED))) {
			throw failure;
		}
		switch (metadata.annotation.failurePolicy()) {
			case FAIL_OPEN:
				this.clients.get(instanceName).metrics().recordRateLimitFailOpen();
				this.listeners.get(instanceName).onFailOpen(key, metadata.rule, failure);
				logger.warn("@RateLimiter on " + method + " failed for " + KeyMasker.fingerprint("rate", key)
						+ " on instance '" + instanceName
						+ "'; FAIL_OPEN executes the method WITHOUT a rate-limit decision", failure);
				return invocation.proceed();
			case FAIL_CLOSED:
			default:
				throw failure;
		}
	}

	private EasyRedisRateLimiter createManager(String instanceName) {
		final EasyRedisClient client;
		try {
			client = this.beanFactory.getBean(EasyRedisClientRegistrar.clientBeanName(instanceName),
					EasyRedisClient.class);
		}
		catch (NoSuchBeanDefinitionException ex) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_UNKNOWN_INSTANCE, instanceName,
					"unknown redis instance referenced by @RateLimiter", ex);
		}
		RateLimitSettings settings = InstanceSpiResolver.resolve(this.beanFactory, RateLimitSettings.class,
				instanceName, RateLimitSettings::defaults);
		RateLimitEventListener listener = InstanceSpiResolver.resolve(this.beanFactory, RateLimitEventListener.class,
				instanceName, RateLimitEventListener::noop);
		this.clients.put(instanceName, client);
		this.listeners.put(instanceName, listener);
		return EasyRedisRateLimiters.create(client, settings, listener);
	}

	@Override
	public void destroy() {
		for (EasyRedisRateLimiter manager : this.managers.values()) {
			try {
				manager.close();
			}
			catch (RuntimeException ex) {
				logger.warn("failed to close EasyRedisRateLimiter manager during shutdown", ex);
			}
		}
		this.managers.clear();
		this.clients.clear();
		this.listeners.clear();
		this.rejectHandlers.clear();
	}

	private static final class MethodRateLimitMetadata {

		private final RateLimiter annotation;

		private final RateLimitRule rule;

		MethodRateLimitMetadata(RateLimiter annotation, RateLimitRule rule) {
			this.annotation = annotation;
			this.rule = rule;
		}

	}

}

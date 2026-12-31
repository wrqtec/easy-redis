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

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.key.KeyMasker;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.lock.EasyLock;
import io.github.easyredis.lock.EasyRedisLock;
import io.github.easyredis.lock.EasyRedisLocks;
import io.github.easyredis.lock.LockDurations;
import io.github.easyredis.lock.LockEventListener;
import io.github.easyredis.lock.LockFailureContext;
import io.github.easyredis.lock.LockFailureHandler;
import io.github.easyredis.lock.LockHandle;
import io.github.easyredis.lock.LockOptions;
import io.github.easyredis.lock.LockSettings;
import io.github.easyredis.lock.LockUsageException;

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
 * Spring AOP interceptor for {@link EasyLock} (design section 11.1 and the unified
 * annotation contract of design section 11). For each annotated method it evaluates the
 * SpEL key, resolves the redis instance, acquires the lock through
 * {@link EasyRedisLock#tryAcquire(String, Duration, LockOptions)}, runs the business
 * method while holding the handle and releases it in a {@code finally} block — there is
 * no window in which the method executes without holding the acquired lock.
 *
 * <p>
 * Failure semantics: an empty acquisition result (definitively not acquired) is governed
 * by {@link EasyLock#failurePolicy() failurePolicy} — {@code FAIL_CLOSED} delegates to
 * the resolved {@link LockFailureHandler} (built-in default throws
 * {@link io.github.easyredis.lock.LockNotAcquiredException}), {@code FAIL_OPEN} logs a
 * warning and executes the method without holding the lock. Redis errors, interrupted
 * waits and result-unknown acquisitions always propagate their exceptions.
 *
 * <p>
 * Lock managers are created lazily per resolved instance via
 * {@link EasyRedisLocks#create(EasyRedisClient, LockSettings, LockEventListener)}, with
 * {@code LockSettings} / {@code LockEventListener} / {@code LockFailureHandler} beans
 * resolved through the same {@code InstanceSpiResolver} layering
 * ({@code @EasyRedisInstance}-qualified, then global) as the rest of the assembly layer,
 * and closed with this interceptor.
 *
 * @author Easy Redis contributors
 */
final class EasyLockInterceptor implements MethodInterceptor, BeanFactoryAware, DisposableBean {

	private static final Log logger = LogFactory.getLog(EasyLockInterceptor.class);

	private final SpelExpressionParser parser = new SpelExpressionParser();

	private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();

	private final ConcurrentMap<Method, MethodLockMetadata> metadataCache = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, Expression> expressionCache = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, EasyRedisLock> managers = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, LockFailureHandler> failureHandlers = new ConcurrentHashMap<>();

	private ListableBeanFactory beanFactory;

	@Override
	public void setBeanFactory(BeanFactory beanFactory) {
		if (!(beanFactory instanceof ListableBeanFactory)) {
			throw new IllegalStateException("EasyLockInterceptor requires a ListableBeanFactory, got " + beanFactory);
		}
		this.beanFactory = (ListableBeanFactory) beanFactory;
	}

	@Override
	public Object invoke(MethodInvocation invocation) throws Throwable {
		Method method = ClassUtils.getMostSpecificMethod(invocation.getMethod(), invocation.getThis().getClass());
		MethodLockMetadata metadata = this.metadataCache.computeIfAbsent(method, (key) -> resolveMetadata(key, method));
		if (metadata == null) {
			return invocation.proceed();
		}
		String instanceName = resolveInstanceName(metadata);
		String lockName = evaluateKey(metadata, method, invocation);
		EasyRedisLock manager = this.managers.computeIfAbsent(instanceName, this::createManager);
		java.util.Optional<LockHandle> acquired = manager.tryAcquire(lockName, metadata.waitTime, metadata.options);
		if (!acquired.isPresent()) {
			return onNotAcquired(metadata, instanceName, lockName, method, invocation);
		}
		LockHandle handle = acquired.get();
		try {
			return invocation.proceed();
		}
		finally {
			handle.close();
		}
	}

	private MethodLockMetadata resolveMetadata(Method cacheKey, Method mostSpecific) {
		EasyLock annotation = AnnotatedElementUtils.findMergedAnnotation(mostSpecific, EasyLock.class);
		if (annotation == null) {
			return null;
		}
		Duration waitTime = LockDurations.parse(annotation.waitTime(), "@EasyLock waitTime");
		if (waitTime.isZero()) {
			throw new LockUsageException("@EasyLock waitTime must be positive on " + mostSpecific);
		}
		LockOptions options = LockOptions.defaults();
		String leaseTime = annotation.leaseTime().trim();
		if (!leaseTime.isEmpty()) {
			Duration lease = LockDurations.parse(leaseTime, "@EasyLock leaseTime");
			if (lease.isZero()) {
				throw new LockUsageException("@EasyLock leaseTime must be positive on " + mostSpecific);
			}
			options = options.withLeaseTime(lease);
		}
		if (annotation.fencing()) {
			options = options.withFencing();
		}
		return new MethodLockMetadata(annotation, waitTime, options);
	}

	private String resolveInstanceName(MethodLockMetadata metadata) {
		String configured = metadata.annotation.instance().trim();
		if (!configured.isEmpty()) {
			return configured;
		}
		EasyRedisRegistryConfig registryConfig = this.beanFactory.getBean(EasyRedisRegistryConfig.class);
		String primary = registryConfig.getPrimaryName();
		if (primary == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_NO_PRIMARY,
					"@EasyLock without instance() requires a resolvable primary instance, but none is configured");
		}
		return primary;
	}

	private String evaluateKey(MethodLockMetadata metadata, Method method, MethodInvocation invocation) {
		Expression expression = this.expressionCache.computeIfAbsent(metadata.annotation.key(),
				this.parser::parseExpression);
		StandardEvaluationContext context = new StandardEvaluationContext();
		context.setBeanResolver(new BeanFactoryResolver(this.beanFactory));
		context.setVariable("method", method);
		context.setVariable("target", invocation.getThis());
		Object[] arguments = invocation.getArguments();
		context.setVariable("args", arguments);
		String[] parameterNames = this.parameterNameDiscoverer.getParameterNames(method);
		for (int i = 0; i < arguments.length; i++) {
			context.setVariable("p" + i, arguments[i]);
			context.setVariable("a" + i, arguments[i]);
			if (parameterNames != null) {
				context.setVariable(parameterNames[i], arguments[i]);
			}
		}
		Object value = expression.getValue(context);
		if (!(value instanceof CharSequence) || !StringUtils.hasText(value.toString())) {
			throw new LockUsageException("@EasyLock key expression '" + metadata.annotation.key() + "' on " + method
					+ " must evaluate to a non-blank String, got " + value);
		}
		return value.toString();
	}

	private Object onNotAcquired(MethodLockMetadata metadata, String instanceName, String lockName, Method method,
			MethodInvocation invocation) throws Throwable {
		switch (metadata.annotation.failurePolicy()) {
			case FAIL_OPEN:
				logger.warn("@EasyLock on " + method + " did not acquire lock "
						+ KeyMasker.fingerprint("lock", lockName) + " on instance '" + instanceName
						+ "' within the wait window; failurePolicy=FAIL_OPEN executes the method WITHOUT holding the lock");
				return invocation.proceed();
			case FAIL_CLOSED:
			default:
				LockFailureHandler handler = this.failureHandlers.computeIfAbsent(instanceName,
						(name) -> InstanceSpiResolver.resolve(this.beanFactory, LockFailureHandler.class, name,
								LockFailureHandler::throwing));
				return handler.handle(new LockFailureContext(instanceName, lockName, method, invocation.getArguments(),
						invocation.getThis()));
		}
	}

	private EasyRedisLock createManager(String instanceName) {
		final EasyRedisClient client;
		try {
			client = this.beanFactory.getBean(EasyRedisClientRegistrar.clientBeanName(instanceName),
					EasyRedisClient.class);
		}
		catch (NoSuchBeanDefinitionException ex) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_UNKNOWN_INSTANCE, instanceName,
					"unknown redis instance referenced by @EasyLock", ex);
		}
		LockSettings settings = InstanceSpiResolver.resolve(this.beanFactory, LockSettings.class, instanceName,
				LockSettings::defaults);
		LockEventListener listener = InstanceSpiResolver.resolve(this.beanFactory, LockEventListener.class,
				instanceName, () -> LockEventListener.NOOP);
		return EasyRedisLocks.create(client, settings, listener);
	}

	@Override
	public void destroy() {
		for (EasyRedisLock manager : this.managers.values()) {
			try {
				manager.close();
			}
			catch (RuntimeException ex) {
				logger.warn("failed to close EasyRedisLock manager during shutdown", ex);
			}
		}
		this.managers.clear();
		this.failureHandlers.clear();
	}

	/**
	 * Per-method cached annotation metadata.
	 */
	private static final class MethodLockMetadata {

		private final EasyLock annotation;

		private final Duration waitTime;

		private final LockOptions options;

		MethodLockMetadata(EasyLock annotation, Duration waitTime, LockOptions options) {
			this.annotation = annotation;
			this.waitTime = waitTime;
			this.options = options;
		}

	}

}

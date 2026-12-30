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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.Assert;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PubSubMessage;
import io.github.easyredis.core.ops.PubSubMessageListener;
import io.github.easyredis.core.ops.PubSubSubscription;

/**
 * Scans Spring beans for {@link RedisListener @RedisListener} methods and subscribes them
 * through the selected instance's {@code PubSubOps}, the easy-redis counterpart of
 * Spring's {@code JmsListenerAnnotationBeanPostProcessor}.
 *
 * <p>
 * <b>Lifecycle.</b> Endpoints are collected during bean post-processing and validated
 * fail-fast at scan time (signature, channels, return type). After all singletons are
 * instantiated, endpoints are grouped per instance, the {@link RedisListenerErrorHandler}
 * is resolved through the standard SPI layering, and the logical channel names are
 * encoded with the instance {@code channel-prefix}. This processor implements
 * {@link SmartLifecycle} at {@link #PHASE PHASE} — between graceful web shutdown and
 * {@link EasyRedisClientLifecycle#PHASE PHASE}: on shutdown it stops first, closes every
 * subscription (no new deliveries), then waits for in-flight listener invocations to
 * finish within the instance shutdown budget before the client connections are closed.
 * When no {@code @RedisListener} exists no instance client is materialized, so no extra
 * connection is ever created.
 *
 * <p>
 * <b>Ordering.</b> Redis delivers the messages of one channel to a subscriber in publish
 * order; each channel subscription dispatches to its listener methods serially on the
 * subscription thread, so listeners of one channel observe a strictly ordered stream.
 * Messages of different channels may interleave. Redis Pub/Sub is at-most-once: no
 * redelivery after failures and no durability while the subscriber is offline.
 *
 * <p>
 * <b>Proxy limitation.</b> For class-based beans and CGLIB proxies the user class is
 * scanned, so annotations on concrete methods are found. For JDK dynamic proxies the
 * target object is not reachable through the proxy; only the implemented interfaces are
 * scanned, hence {@code @RedisListener} must be placed on the interface method.
 * Annotations hidden behind a JDK proxy (on the implementation class) are not detected —
 * prefer {@code proxyTargetClass=true} (the Spring Boot default) in that case.
 *
 * @author Easy Redis contributors
 * @see RedisListener
 * @see RedisListenerErrorHandler
 */
public final class RedisListenerAnnotationBeanPostProcessor
		implements BeanPostProcessor, BeanFactoryAware, SmartInitializingSingleton, SmartLifecycle, Ordered {

	/**
	 * Lifecycle phase: after web graceful shutdown, before
	 * {@link EasyRedisClientLifecycle#PHASE PHASE}, so listeners stop (and stop receiving
	 * new messages) before the underlying connections close.
	 */
	public static final int PHASE = EasyRedisClientLifecycle.PHASE + 512;

	private static final Log logger = LogFactory.getLog(RedisListenerAnnotationBeanPostProcessor.class);

	private static final long DEFAULT_STOP_BUDGET_MILLIS = 5000;

	private final List<ListenerEndpoint> endpoints = new ArrayList<>();

	private final List<InstanceListenerGroup> groups = new ArrayList<>();

	private final AtomicBoolean running = new AtomicBoolean();

	private volatile BeanFactory beanFactory;

	private volatile boolean lifecycleStarted;

	@Override
	public void setBeanFactory(BeanFactory beanFactory) {
		this.beanFactory = beanFactory;
	}

	private ListableBeanFactory listableBeanFactory() {
		Assert.state(this.beanFactory instanceof ListableBeanFactory,
				"RedisListenerAnnotationBeanPostProcessor requires a ListableBeanFactory");
		return (ListableBeanFactory) this.beanFactory;
	}

	@Override
	public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
		if (this.lifecycleStarted) {
			return bean;
		}
		Class<?> userClass = ClassUtils.getUserClass(bean.getClass());
		if (Proxy.isProxyClass(userClass)) {
			// JDK proxy: the target object is unreachable; scan interfaces only.
			for (Class<?> interfaceClass : ClassUtils.getAllInterfacesForClass(userClass)) {
				scanInterface(bean, beanName, interfaceClass);
			}
		}
		else {
			scanUserClass(bean, beanName, userClass);
		}
		return bean;
	}

	private void scanInterface(Object bean, String beanName, Class<?> interfaceClass) {
		for (Method method : interfaceClass.getMethods()) {
			RedisListener annotation = AnnotatedElementUtils.findMergedAnnotation(method, RedisListener.class);
			if (annotation != null) {
				registerEndpoint(bean, beanName, method, annotation);
			}
		}
	}

	private void scanUserClass(Object bean, String beanName, Class<?> userClass) {
		Map<Method, RedisListener> annotated = MethodIntrospector.selectMethods(userClass,
				(MethodIntrospector.MetadataLookup<RedisListener>) method -> AnnotatedElementUtils
					.findMergedAnnotation(method, RedisListener.class));
		annotated.forEach((method, annotation) -> registerEndpoint(bean, beanName, method, annotation));
	}

	private void registerEndpoint(Object bean, String beanName, Method method, RedisListener annotation) {
		String description = method.getDeclaringClass().getSimpleName() + "#" + method.getName();
		validateSignature(beanName, method, description);
		String[] channels = annotation.channels();
		if (channels.length == 0) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"@RedisListener method '" + description + "' on bean '" + beanName
							+ "' declares no channels; set at least one logical channel name");
		}
		Set<String> channelSet = new LinkedHashSet<>();
		for (String channel : channels) {
			String trimmed = channel.trim();
			if (trimmed.isEmpty()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
						"@RedisListener method '" + description + "' on bean '" + beanName
								+ "' declares an empty channel name");
			}
			if (!channelSet.add(trimmed)) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
						"@RedisListener method '" + description + "' on bean '" + beanName + "' lists channel '"
								+ trimmed + "' twice");
			}
		}
		ReflectionUtils.makeAccessible(method);
		this.endpoints
			.add(new ListenerEndpoint(beanName, bean, method, annotation.instance(), channelSet, description));
	}

	private void validateSignature(String beanName, Method method, String description) {
		if (method.getReturnType() != void.class) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"@RedisListener method '" + description + "' on bean '" + beanName
							+ "' must return void; Redis Pub/Sub has no reply channel");
		}
		Class<?>[] parameterTypes = method.getParameterTypes();
		if (parameterTypes.length < 1 || parameterTypes.length > 2) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"@RedisListener method '" + description + "' on bean '" + beanName
							+ "' must declare one payload parameter, optionally followed by a PubSubMessage parameter"
							+ " (e.g. void on(OrderEvent event) or void on(byte[] payload, PubSubMessage message))");
		}
		if (parameterTypes.length == 2 && parameterTypes[1] != PubSubMessage.class) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"@RedisListener method '" + description + "' on bean '" + beanName
							+ "' has an invalid second parameter of type " + parameterTypes[1].getSimpleName()
							+ "; only PubSubMessage is supported as second parameter");
		}
	}

	@Override
	public void afterSingletonsInstantiated() {
		if (this.endpoints.isEmpty()) {
			return;
		}
		EasyRedisRegistryConfig registryConfig = this.beanFactory.getBean(EasyRedisRegistryConfig.class);
		Map<String, List<ListenerEndpoint>> byInstance = new LinkedHashMap<>();
		for (ListenerEndpoint endpoint : this.endpoints) {
			String instanceName = resolveInstanceName(registryConfig, endpoint);
			byInstance.computeIfAbsent(instanceName, key -> new ArrayList<>()).add(endpoint);
		}
		byInstance.forEach((instanceName, groupEndpoints) -> {
			RedisListenerErrorHandler errorHandler = InstanceSpiResolver.resolve(listableBeanFactory(),
					RedisListenerErrorHandler.class, instanceName, LoggingRedisListenerErrorHandler::new);
			this.groups.add(new InstanceListenerGroup(instanceName, groupEndpoints, errorHandler,
					stopBudgetMillis(registryConfig, instanceName)));
		});
	}

	private String resolveInstanceName(EasyRedisRegistryConfig registryConfig, ListenerEndpoint endpoint) {
		String attribute = endpoint.instanceAttribute.trim();
		String instanceName = attribute.isEmpty() ? registryConfig.getPrimaryName() : attribute;
		if (instanceName == null || !registryConfig.getInstances().containsKey(instanceName)) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_UNKNOWN_INSTANCE,
					attribute.isEmpty() ? "<primary>" : attribute,
					"@RedisListener method '" + endpoint.description + "' on bean '" + endpoint.beanName
							+ "' references an unknown Redis instance; configure it via 'easy.redis.instances' or use"
							+ " the primary instance by leaving instance() empty");
		}
		return instanceName;
	}

	private long stopBudgetMillis(EasyRedisRegistryConfig registryConfig, String instanceName) {
		try {
			return registryConfig.getInstance(instanceName).getShutdown().getDrainTimeout().toMillis();
		}
		catch (RuntimeException ex) {
			return DEFAULT_STOP_BUDGET_MILLIS;
		}
	}

	@Override
	public void start() {
		if (this.running.compareAndSet(false, true)) {
			for (InstanceListenerGroup group : this.groups) {
				group.start(clientFor(group.instanceName));
			}
			this.lifecycleStarted = true;
		}
	}

	private EasyRedisClient clientFor(String instanceName) {
		String beanName = EasyRedisClientRegistrar.clientBeanName(instanceName);
		if (!this.beanFactory.containsBean(beanName)) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_UNKNOWN_INSTANCE, instanceName,
					"@RedisListener listeners exist for instance '" + instanceName + "' but no EasyRedisClient bean '"
							+ beanName + "' is registered; enable easy.redis auto-configuration or register the"
							+ " client manually");
		}
		return this.beanFactory.getBean(beanName, EasyRedisClient.class);
	}

	@Override
	public void stop() {
		if (this.running.compareAndSet(true, false)) {
			for (InstanceListenerGroup group : this.groups) {
				group.stop();
			}
		}
	}

	@Override
	public boolean isRunning() {
		return this.running.get();
	}

	@Override
	public boolean isAutoStartup() {
		return true;
	}

	@Override
	public int getPhase() {
		return PHASE;
	}

	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE;
	}

	/**
	 * One scanned {@code @RedisListener} method.
	 */
	private static final class ListenerEndpoint {

		private final String beanName;

		private final Object target;

		private final Method method;

		private final String instanceAttribute;

		private final Set<String> channels;

		private final String description;

		ListenerEndpoint(String beanName, Object target, Method method, String instanceAttribute, Set<String> channels,
				String description) {
			this.beanName = beanName;
			this.target = target;
			this.method = method;
			this.instanceAttribute = instanceAttribute;
			this.channels = channels;
			this.description = description;
		}

	}

	/**
	 * All listener endpoints of one instance: one multiplexed subscription per channel.
	 */
	private static final class InstanceListenerGroup {

		private final String instanceName;

		private final List<ListenerEndpoint> endpoints;

		private final RedisListenerErrorHandler errorHandler;

		private final long stopBudgetMillis;

		private final AtomicInteger inFlight = new AtomicInteger();

		private final List<PubSubSubscription> subscriptions = new ArrayList<>();

		InstanceListenerGroup(String instanceName, List<ListenerEndpoint> endpoints,
				RedisListenerErrorHandler errorHandler, long stopBudgetMillis) {
			this.instanceName = instanceName;
			this.endpoints = endpoints;
			this.errorHandler = errorHandler;
			this.stopBudgetMillis = stopBudgetMillis;
		}

		void start(EasyRedisClient client) {
			Map<String, List<ListenerEndpoint>> byChannel = new LinkedHashMap<>();
			for (ListenerEndpoint endpoint : this.endpoints) {
				for (String channel : endpoint.channels) {
					byChannel.computeIfAbsent(channel, key -> new ArrayList<>()).add(endpoint);
				}
			}
			byChannel.forEach((channel, channelEndpoints) -> {
				ChannelDispatcher dispatcher = new ChannelDispatcher(channel, channelEndpoints);
				this.subscriptions.add(client.pubSub().subscribe(channel, dispatcher));
			});
		}

		void stop() {
			for (PubSubSubscription subscription : this.subscriptions) {
				try {
					subscription.close();
				}
				catch (RuntimeException ex) {
					logger.warn("Failed to close Pub/Sub subscription of instance '" + this.instanceName + "'", ex);
				}
			}
			long deadline = System.currentTimeMillis() + this.stopBudgetMillis;
			while (this.inFlight.get() > 0 && System.currentTimeMillis() < deadline) {
				try {
					Thread.sleep(5);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					break;
				}
			}
			int remaining = this.inFlight.get();
			if (remaining > 0) {
				logger.warn("Redis listener group of instance '" + this.instanceName + "' stopped with " + remaining
						+ " in-flight listener invocation(s) after waiting " + this.stopBudgetMillis + "ms");
			}
		}

		/**
		 * Serial dispatcher for one channel: listeners run in registration order on the
		 * subscription thread, preserving publish order per channel.
		 */
		private final class ChannelDispatcher implements PubSubMessageListener {

			private final String channel;

			private final List<ListenerEndpoint> channelEndpoints;

			ChannelDispatcher(String channel, List<ListenerEndpoint> channelEndpoints) {
				this.channel = channel;
				this.channelEndpoints = channelEndpoints;
			}

			@Override
			public void onMessage(PubSubMessage message) {
				for (ListenerEndpoint endpoint : this.channelEndpoints) {
					inFlight.incrementAndGet();
					try {
						invoke(endpoint, message);
					}
					catch (Throwable ex) {
						reportError(endpoint, ex);
					}
					finally {
						inFlight.decrementAndGet();
					}
				}
			}

			private void invoke(ListenerEndpoint endpoint, PubSubMessage message) throws Throwable {
				Object payload = convert(endpoint.method, message);
				try {
					if (endpoint.method.getParameterCount() == 2) {
						endpoint.method.invoke(endpoint.target, payload, message);
					}
					else {
						endpoint.method.invoke(endpoint.target, payload);
					}
				}
				catch (InvocationTargetException ex) {
					throw ex.getTargetException();
				}
			}

			private Object convert(Method method, PubSubMessage message) {
				Class<?> parameterType = method.getParameterTypes()[0];
				if (parameterType == PubSubMessage.class) {
					return message;
				}
				if (parameterType == byte[].class) {
					return message.getPayload();
				}
				if (CharSequence.class.isAssignableFrom(parameterType)) {
					return new String(message.getPayload(), StandardCharsets.UTF_8);
				}
				return message.payload(method.getGenericParameterTypes()[0]);
			}

			private void reportError(ListenerEndpoint endpoint, Throwable error) {
				try {
					errorHandler.onError(instanceName, this.channel, endpoint.description, error);
				}
				catch (Throwable handlerError) {
					logger.error(
							"RedisListenerErrorHandler threw while reporting failure of '" + endpoint.description + "'",
							handlerError);
				}
			}

		}

	}

}

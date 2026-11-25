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

import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.context.WebServerGracefulShutdownLifecycle;
import org.springframework.context.annotation.Configuration;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.ShutdownSettings;
import io.github.easyredis.core.health.RedisHealthChecker;
import io.github.easyredis.core.ops.AsyncEasyRedisClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.GeoOps;
import io.github.easyredis.core.ops.HashOps;
import io.github.easyredis.core.ops.HyperLogLogOps;
import io.github.easyredis.core.ops.KeyOps;
import io.github.easyredis.core.ops.ListOps;
import io.github.easyredis.core.ops.MultiResult;
import io.github.easyredis.core.ops.PipelineCallback;
import io.github.easyredis.core.ops.PipelineResult;
import io.github.easyredis.core.ops.PubSubMessage;
import io.github.easyredis.core.ops.PubSubMessageListener;
import io.github.easyredis.core.ops.PubSubOps;
import io.github.easyredis.core.ops.PubSubOverflowHandler;
import io.github.easyredis.core.ops.PubSubOverflowPolicy;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.ops.ScanOps;
import io.github.easyredis.core.ops.ScriptOps;
import io.github.easyredis.core.ops.SetOps;
import io.github.easyredis.core.ops.StringOps;
import io.github.easyredis.core.ops.TransactionCallback;
import io.github.easyredis.core.ops.ZSetOps;
import io.github.easyredis.core.scope.EasyRedisWorkScope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ER-145 {@code @RedisListener} tests on the Boot 2 line: annotation parsing and
 * signature validation, default/named instance routing, per-channel ordering, exception
 * isolation, error-handler override, conversion paths and lifecycle behavior. Uses a fake
 * {@link PubSubOps} seam; no real Redis is involved.
 */
class RedisListenerAnnotationBeanPostProcessorTests {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(EasyRedisAutoConfiguration.class, EasyRedisJacksonConfiguration.class))
		.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379");

	@Test
	void registersProcessorByDefault() {
		this.contextRunner
			.run((context) -> assertThat(context).hasSingleBean(RedisListenerAnnotationBeanPostProcessor.class));
	}

	@Test
	void backsOffWhenDisabled() {
		new ApplicationContextRunner()
			.withConfiguration(
					AutoConfigurations.of(EasyRedisAutoConfiguration.class, EasyRedisJacksonConfiguration.class))
			.withPropertyValues("easy.redis.enabled=false")
			.run((context) -> {
				assertThat(context).doesNotHaveBean(RedisListenerAnnotationBeanPostProcessor.class);
				assertThat(context).doesNotHaveBean(EasyRedisClient.class);
			});
	}

	@Test
	void doesNotMaterializeAnyClientWhenNoListenerExists() {
		this.contextRunner.run((context) -> {
			EasyRedisClientFactoryBean factoryBean = (EasyRedisClientFactoryBean) context.getBean("&easyRedisClient");
			assertThat(factoryBean.isCreated()).isFalse();
			assertThat(context.getBean(RedisListenerAnnotationBeanPostProcessor.class).isRunning()).isTrue();
		});
	}

	@Test
	void materializesClientAndSubscribesOnStartOnly() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(new StringListener(), "stringListener");
		processor.afterSingletonsInstantiated();
		assertThat(pubSub.subscriptions).isEmpty();
		processor.start();
		assertThat(pubSub.channels()).containsExactly("events");
		processor.stop();
		assertThat(pubSub.subscriptions.get(0).closed).isTrue();
	}

	@Test
	void rejectsNonVoidReturnType() {
		assertThatThrownBy(() -> scan(new InvalidNonVoid())).hasMessageContaining("InvalidNonVoid#onMessage")
			.hasMessageContaining("must return void");
	}

	@Test
	void rejectsZeroParameters() {
		assertThatThrownBy(() -> scan(new InvalidNoParams())).hasMessageContaining("InvalidNoParams#onMessage")
			.hasMessageContaining("must declare one payload parameter");
	}

	@Test
	void rejectsThreeParameters() {
		assertThatThrownBy(() -> scan(new InvalidThreeParams())).hasMessageContaining("InvalidThreeParams#onMessage")
			.hasMessageContaining("must declare one payload parameter");
	}

	@Test
	void rejectsInvalidSecondParameter() {
		assertThatThrownBy(() -> scan(new InvalidBadSecond())).hasMessageContaining("InvalidBadSecond#onMessage")
			.hasMessageContaining("only PubSubMessage is supported as second parameter");
	}

	@Test
	void rejectsMissingChannels() {
		assertThatThrownBy(() -> scan(new InvalidNoChannels())).hasMessageContaining("InvalidNoChannels#onMessage")
			.hasMessageContaining("declares no channels");
	}

	@Test
	void rejectsUnknownInstance() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(new UnknownInstanceListener(), "unknownInstanceListener");
		assertThatThrownBy(processor::afterSingletonsInstantiated).hasMessageContaining("ghost")
			.hasMessageContaining("unknown Redis instance");
	}

	@Test
	void routesEmptyInstanceToPrimaryAndExplicitDefaultToDefault() {
		DefaultListableBeanFactory beanFactory = beanFactoryWithPrimary("secondary");
		RecordingPubSubOps defaultPubSub = new RecordingPubSubOps();
		RecordingPubSubOps secondaryPubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(defaultPubSub));
		beanFactory.registerSingleton("secondaryRedisClient", new StubClient(secondaryPubSub));
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(new EmptyInstanceListener(), "emptyInstanceListener");
		processor.postProcessAfterInitialization(new ExplicitDefaultListener(), "explicitDefaultListener");
		processor.afterSingletonsInstantiated();
		processor.start();
		// Empty instance resolves to the primary (secondary); explicit "default" stays
		// default.
		assertThat(secondaryPubSub.channels()).containsExactly("toPrimary");
		assertThat(defaultPubSub.channels()).containsExactly("toDefault");
	}

	@Test
	void deliversMessagesOfOneChannelInOrder() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		RecordingStringListener listener = new RecordingStringListener();
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(listener, "listener");
		processor.afterSingletonsInstantiated();
		processor.start();
		PubSubMessageListener dispatcher = pubSub.listenerFor("events");
		List<String> expected = new ArrayList<>();
		for (int i = 0; i < 200; i++) {
			expected.add("m-" + i);
			dispatcher.onMessage(message("events", "m-" + i));
		}
		assertThat(listener.received).containsExactlyElementsOf(expected);
	}

	@Test
	void multiplexesSeveralListenersOfOneChannelInRegistrationOrder() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		List<String> calls = new CopyOnWriteArrayList<>();
		RecordingStringListener first = new RecordingStringListener(calls, "first:");
		RecordingStringListener second = new RecordingStringListener(calls, "second:");
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(first, "first");
		processor.postProcessAfterInitialization(second, "second");
		processor.afterSingletonsInstantiated();
		processor.start();
		assertThat(pubSub.subscriptions).hasSize(1);
		pubSub.listenerFor("events").onMessage(message("events", "hello"));
		assertThat(calls).containsExactly("first:hello", "second:hello");
	}

	@Test
	void isolatesListenerFailuresFromOtherListenersAndLaterMessages() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		RecordingStringListener healthy = new RecordingStringListener();
		RecordingErrorHandler errorHandler = new RecordingErrorHandler();
		beanFactory.registerSingleton("errorHandler", errorHandler);
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(new ThrowingListener(), "failing");
		processor.postProcessAfterInitialization(healthy, "healthy");
		processor.afterSingletonsInstantiated();
		processor.start();
		PubSubMessageListener dispatcher = pubSub.listenerFor("events");
		dispatcher.onMessage(message("events", "first"));
		dispatcher.onMessage(message("events", "second"));
		assertThat(healthy.received).containsExactly("first", "second");
		assertThat(errorHandler.errors).hasSize(2);
		assertThat(errorHandler.errors.get(0).channel).isEqualTo("events");
		assertThat(errorHandler.errors.get(0).instanceName).isEqualTo("default");
		assertThat(errorHandler.errors.get(0).method).isEqualTo("ThrowingListener#onMessage");
		assertThat(errorHandler.errors.get(0).error).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void survivesThrowingErrorHandler() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		RecordingStringListener healthy = new RecordingStringListener();
		beanFactory.registerSingleton("errorHandler", (RedisListenerErrorHandler) (i, c, m, e) -> {
			throw new IllegalStateException("handler broken");
		});
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(new ThrowingListener(), "failing");
		processor.postProcessAfterInitialization(healthy, "healthy");
		processor.afterSingletonsInstantiated();
		processor.start();
		pubSub.listenerFor("events").onMessage(message("events", "one"));
		assertThat(healthy.received).containsExactly("one");
	}

	@Test
	void resolvesInstanceQualifiedErrorHandlerOverGlobal() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		RecordingErrorHandler global = new RecordingErrorHandler();
		QualifiedDefaultErrorHandler qualified = new QualifiedDefaultErrorHandler();
		beanFactory.registerSingleton("globalHandler", global);
		beanFactory.registerSingleton("qualifiedHandler", qualified);
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(new ThrowingListener(), "failing");
		processor.afterSingletonsInstantiated();
		processor.start();
		pubSub.listenerFor("events").onMessage(message("events", "x"));
		assertThat(qualified.errors).hasSize(1);
		assertThat(global.errors).isEmpty();
	}

	@Test
	void convertsPayloadsByParameterType() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		AllShapesListener listener = new AllShapesListener();
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(listener, "allShapes");
		processor.afterSingletonsInstantiated();
		processor.start();
		pubSub.listenerFor("strings").onMessage(message("strings", "text"));
		pubSub.listenerFor("bytes").onMessage(message("bytes", "raw"));
		pubSub.listenerFor("events").onMessage(message("events", "decoded"));
		pubSub.listenerFor("messages").onMessage(message("messages", "whole"));
		pubSub.listenerFor("pairs").onMessage(message("pairs", "paired"));
		assertThat(listener.stringValue).isEqualTo("text");
		assertThat(listener.bytesValue).isEqualTo("raw".getBytes(StandardCharsets.UTF_8));
		assertThat(listener.pojoValue).isEqualTo("decoded");
		assertThat(listener.messageOnly).isNotNull();
		assertThat(listener.messageOnly.getChannel()).isEqualTo("messages");
		assertThat(listener.pairPojo).isEqualTo("paired");
		assertThat(listener.pairMessage).isNotNull();
		assertThat(listener.pairMessage.getChannel()).isEqualTo("pairs");
	}

	@Test
	void decodesGenericCollectionsViaType() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		GenericListListener listener = new GenericListListener();
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(listener, "genericList");
		processor.afterSingletonsInstantiated();
		processor.start();
		BiFunction<byte[], java.lang.reflect.Type, ?> decoder = (bytes, type) -> {
			assertThat(type.getTypeName()).isEqualTo("java.util.List<"
					+ RedisListenerAnnotationBeanPostProcessorTests.RecordedEvent.class.getName() + ">");
			return Collections.singletonList(new RecordedEvent(new String(bytes, StandardCharsets.UTF_8)));
		};
		pubSub.listenerFor("lists").onMessage(message("default", "lists", "v1", decoder));
		assertThat(listener.listsValue).hasSize(1);
		assertThat(listener.listsValue.get(0).value).isEqualTo("v1");
	}

	@Test
	void reportsDeserializationFailuresThroughErrorHandlerAndContinues() {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		RecordingErrorHandler errorHandler = new RecordingErrorHandler();
		beanFactory.registerSingleton("errorHandler", errorHandler);
		PojoListener listener = new PojoListener();
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(listener, "pojoListener");
		processor.afterSingletonsInstantiated();
		processor.start();
		pubSub.listenerFor("events").onMessage(message("events", "boom"));
		pubSub.listenerFor("events").onMessage(message("events", "fine"));
		assertThat(errorHandler.errors).hasSize(1);
		assertThat(errorHandler.errors.get(0).error.getMessage()).isEqualTo("cannot decode");
		assertThat(listener.received).containsExactly("fine");
	}

	@Test
	void stopWaitsBoundedForInFlightInvocationsAndIsIdempotent() throws Exception {
		DefaultListableBeanFactory beanFactory = configuredBeanFactory();
		RecordingPubSubOps pubSub = new RecordingPubSubOps();
		beanFactory.registerSingleton("easyRedisClient", new StubClient(pubSub));
		SlowListener slow = new SlowListener();
		RedisListenerAnnotationBeanPostProcessor processor = processorWith(beanFactory);
		processor.postProcessAfterInitialization(slow, "slow");
		processor.afterSingletonsInstantiated();
		processor.start();
		Thread invoker = new Thread(() -> pubSub.listenerFor("events").onMessage(message("events", "slow")));
		invoker.start();
		assertThat(slow.entered.await(5, TimeUnit.SECONDS)).isTrue();
		long started = System.currentTimeMillis();
		processor.stop();
		long waited = System.currentTimeMillis() - started;
		assertThat(waited).isLessThan(2000);
		assertThat(slow.received).isEmpty();
		slow.release.countDown();
		invoker.join(5000);
		assertThat(slow.received).containsExactly("slow");
		// Idempotent: closing an already closed subscription does not throw.
		processor.stop();
		processor.stop();
	}

	@Test
	void lifecyclePhaseSitsBetweenWebGracefulShutdownAndClient() {
		assertThat(RedisListenerAnnotationBeanPostProcessor.PHASE).isEqualTo(EasyRedisClientLifecycle.PHASE + 512)
			.isLessThan(WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE);
	}

	@Test
	void autoConfigurationExposesListenerProcessorBean() {
		// The registrar rejects same-named user beans, and the real client connects
		// eagerly on
		// subscribe, so the assembled start path is covered by direct tests with stub
		// clients;
		// here we pin the auto-configuration contract.
		assertThat(EasyRedisAutoConfiguration.easyRedisListenerAnnotationBeanPostProcessor())
			.isInstanceOf(RedisListenerAnnotationBeanPostProcessor.class);
	}

	private static void scan(Object bean) {
		new RedisListenerAnnotationBeanPostProcessor().postProcessAfterInitialization(bean, "bean");
	}

	private static RedisListenerAnnotationBeanPostProcessor processorWith(DefaultListableBeanFactory beanFactory) {
		RedisListenerAnnotationBeanPostProcessor processor = new RedisListenerAnnotationBeanPostProcessor();
		processor.setBeanFactory(beanFactory);
		return processor;
	}

	private static DefaultListableBeanFactory configuredBeanFactory() {
		return beanFactoryWithPrimary("default");
	}

	private static DefaultListableBeanFactory beanFactoryWithPrimary(String primaryName) {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		EasyRedisRegistryConfig registryConfig = EasyRedisRegistryConfig
			.of(Arrays.asList(instanceConfig("default"), instanceConfig("secondary")), primaryName);
		beanFactory.registerSingleton("easyRedisRegistryConfig", registryConfig);
		return beanFactory;
	}

	private static EasyRedisInstanceConfig instanceConfig(String name) {
		return EasyRedisInstanceConfig.builder(name, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.shutdown(ShutdownSettings.builder().drainTimeout(Duration.ofMillis(800)).build())
			.build();
	}

	private static PubSubMessage message(String channel, String payload) {
		return message("default", channel, payload, defaultDecoder());
	}

	private static PubSubMessage message(String instanceName, String channel, String payload,
			BiFunction<byte[], java.lang.reflect.Type, ?> decoder) {
		try {
			Constructor<PubSubMessage> constructor = PubSubMessage.class.getDeclaredConstructor(String.class,
					String.class, String.class, byte[].class, BiFunction.class);
			constructor.setAccessible(true);
			return constructor.newInstance(instanceName, channel, null, payload.getBytes(StandardCharsets.UTF_8),
					decoder);
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static BiFunction<byte[], java.lang.reflect.Type, ?> defaultDecoder() {
		return (bytes, type) -> {
			String text = new String(bytes, StandardCharsets.UTF_8);
			if ("boom".equals(text)) {
				throw new IllegalStateException("cannot decode");
			}
			return text;
		};
	}

	private static final class RecordingPubSubOps implements PubSubOps {

		private final List<RecordingSubscription> subscriptions = new CopyOnWriteArrayList<>();

		@Override
		public long publish(String channel, Object value) {
			throw new UnsupportedOperationException();
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener) {
			RecordingSubscription subscription = new RecordingSubscription(channel, listener);
			this.subscriptions.add(subscription);
			return subscription;
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener,
				PubSubOverflowPolicy overflowPolicy) {
			throw new UnsupportedOperationException();
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener,
				PubSubOverflowHandler overflowHandler) {
			throw new UnsupportedOperationException();
		}

		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener) {
			throw new UnsupportedOperationException();
		}

		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
				PubSubOverflowPolicy overflowPolicy) {
			throw new UnsupportedOperationException();
		}

		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
				PubSubOverflowHandler overflowHandler) {
			throw new UnsupportedOperationException();
		}

		List<String> channels() {
			List<String> channels = new ArrayList<>();
			for (RecordingSubscription subscription : this.subscriptions) {
				channels.add(subscription.channel);
			}
			return channels;
		}

		PubSubMessageListener listenerFor(String channel) {
			for (RecordingSubscription subscription : this.subscriptions) {
				if (subscription.channel.equals(channel)) {
					return subscription.listener;
				}
			}
			throw new IllegalStateException("no subscription for channel " + channel);
		}

	}

	private static final class RecordingSubscription implements PubSubSubscription {

		private final String channel;

		private final PubSubMessageListener listener;

		private volatile boolean closed;

		private RecordingSubscription(String channel, PubSubMessageListener listener) {
			this.channel = channel;
			this.listener = listener;
		}

		@Override
		public String getChannel() {
			return this.channel;
		}

		@Override
		public boolean isActive() {
			return !this.closed;
		}

		@Override
		public void close() {
			this.closed = true;
		}

	}

	private static final class StubClient implements EasyRedisClient {

		private final PubSubOps pubSub;

		private StubClient(PubSubOps pubSub) {
			this.pubSub = pubSub;
		}

		@Override
		public StringOps string() {
			throw new UnsupportedOperationException();
		}

		@Override
		public HashOps hash() {
			throw new UnsupportedOperationException();
		}

		@Override
		public ListOps list() {
			throw new UnsupportedOperationException();
		}

		@Override
		public SetOps set() {
			throw new UnsupportedOperationException();
		}

		@Override
		public ZSetOps zset() {
			throw new UnsupportedOperationException();
		}

		@Override
		public GeoOps geo() {
			throw new UnsupportedOperationException();
		}

		@Override
		public HyperLogLogOps hyperLogLog() {
			throw new UnsupportedOperationException();
		}

		@Override
		public ScriptOps script() {
			throw new UnsupportedOperationException();
		}

		@Override
		public PubSubOps pubSub() {
			return this.pubSub;
		}

		@Override
		public ScanOps scan() {
			throw new UnsupportedOperationException();
		}

		@Override
		public KeyOps keys() {
			throw new UnsupportedOperationException();
		}

		@Override
		public RedisHealthChecker healthChecker() {
			throw new UnsupportedOperationException();
		}

		@Override
		public AsyncEasyRedisClient async() {
			throw new UnsupportedOperationException();
		}

		@Override
		public PipelineResult pipeline(PipelineCallback callback) {
			throw new UnsupportedOperationException();
		}

		@Override
		public MultiResult transaction(TransactionCallback callback) {
			throw new UnsupportedOperationException();
		}

		@Override
		public EasyRedisWorkScope openScope() {
			throw new UnsupportedOperationException();
		}

		@Override
		public String getInstanceName() {
			return "stub";
		}

		@Override
		public void close() {
		}

	}

	private static class RecordingErrorHandler implements RedisListenerErrorHandler {

		final List<RecordedError> errors = new CopyOnWriteArrayList<>();

		@Override
		public void onError(String instanceName, String channel, String listenerMethod, Throwable error) {
			this.errors.add(new RecordedError(instanceName, channel, listenerMethod, error));
		}

	}

	@EasyRedisInstance("default")
	private static final class QualifiedDefaultErrorHandler extends RecordingErrorHandler {

	}

	private static final class RecordedError {

		private final String instanceName;

		private final String channel;

		private final String method;

		private final Throwable error;

		private RecordedError(String instanceName, String channel, String method, Throwable error) {
			this.instanceName = instanceName;
			this.channel = channel;
			this.method = method;
			this.error = error;
		}

	}

	private static final class RecordedEvent {

		private final String value;

		private RecordedEvent(String value) {
			this.value = value;
		}

	}

	// --- listener fixtures ---------------------------------------------------

	static class StringListener {

		final List<String> received = new CopyOnWriteArrayList<>();

		@RedisListener(channels = "events")
		void onMessage(String payload) {
			this.received.add(payload);
		}

	}

	static class RecordingStringListener {

		final List<String> received = new CopyOnWriteArrayList<>();

		private final List<String> calls;

		private final String prefix;

		RecordingStringListener() {
			this(new CopyOnWriteArrayList<>(), null);
		}

		RecordingStringListener(List<String> calls, String prefix) {
			this.calls = calls;
			this.prefix = prefix;
		}

		@RedisListener(channels = "events")
		void onMessage(String payload) {
			this.received.add(payload);
			if (this.calls != null) {
				this.calls.add(this.prefix + payload);
			}
		}

	}

	static class ThrowingListener {

		@RedisListener(channels = "events")
		void onMessage(String payload) {
			throw new IllegalStateException("listener failed on " + payload);
		}

	}

	static class PojoListener {

		final List<Object> received = new CopyOnWriteArrayList<>();

		@RedisListener(channels = "events")
		void onMessage(Object event) {
			this.received.add(event);
		}

	}

	static class GenericListListener {

		volatile List<RecordedEvent> listsValue;

		@RedisListener(channels = "lists")
		void onMessage(List<RecordedEvent> events) {
			this.listsValue = events;
		}

	}

	static class SlowListener {

		final List<String> received = new CopyOnWriteArrayList<>();

		final CountDownLatch entered = new CountDownLatch(1);

		final CountDownLatch release = new CountDownLatch(1);

		@RedisListener(channels = "events")
		void onMessage(String payload) {
			this.entered.countDown();
			try {
				this.release.await(10, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			this.received.add(payload);
		}

	}

	static class AllShapesListener {

		volatile String stringValue;

		volatile byte[] bytesValue;

		volatile Object pojoValue;

		volatile PubSubMessage messageOnly;

		volatile Object pairPojo;

		volatile PubSubMessage pairMessage;

		@RedisListener(channels = "strings")
		void onString(String payload) {
			this.stringValue = payload;
		}

		@RedisListener(channels = "bytes")
		void onBytes(byte[] payload) {
			this.bytesValue = payload;
		}

		@RedisListener(channels = "events")
		void onPojo(Object event) {
			this.pojoValue = event;
		}

		@RedisListener(channels = "messages")
		void onMessage(PubSubMessage message) {
			this.messageOnly = message;
		}

		@RedisListener(channels = "pairs")
		void onPair(Object event, PubSubMessage message) {
			this.pairPojo = event;
			this.pairMessage = message;
		}

	}

	static class EmptyInstanceListener {

		@RedisListener(channels = "toPrimary")
		void onMessage(String payload) {
		}

	}

	static class ExplicitDefaultListener {

		@RedisListener(channels = "toDefault", instance = "default")
		void onMessage(String payload) {
		}

	}

	static class UnknownInstanceListener {

		@RedisListener(channels = "events", instance = "ghost")
		void onMessage(String payload) {
		}

	}

	static class InvalidNonVoid {

		@RedisListener(channels = "events")
		String onMessage(String payload) {
			return payload;
		}

	}

	static class InvalidNoParams {

		@RedisListener(channels = "events")
		void onMessage() {
		}

	}

	static class InvalidThreeParams {

		@RedisListener(channels = "events")
		void onMessage(String first, String second, String third) {
		}

	}

	static class InvalidBadSecond {

		@RedisListener(channels = "events")
		void onMessage(String payload, String wrong) {
		}

	}

	static class InvalidNoChannels {

		@RedisListener
		void onMessage(String payload) {
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class ListenerConfiguration {

		@org.springframework.context.annotation.Bean
		StringListener stringListener() {
			return new StringListener();
		}

	}

}

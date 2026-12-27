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

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.lock.AspectLockServer;
import io.github.easyredis.lock.EasyLock;
import io.github.easyredis.lock.EasyRedisLock;
import io.github.easyredis.lock.EasyRedisLocks;
import io.github.easyredis.lock.LockFailureContext;
import io.github.easyredis.lock.LockFailureHandler;
import io.github.easyredis.lock.LockFailurePolicy;
import io.github.easyredis.lock.LockHandle;
import io.github.easyredis.lock.LockNotAcquiredException;
import io.github.easyredis.lock.LockSettings;
import org.junit.jupiter.api.Test;

import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.BeanFactoryTransactionAttributeSourceAdvisor;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ER-204 behavior contract for the real Spring proxy, lock interceptor and transaction
 * advisor. Redis is replaced only at the transport boundary by {@link AspectLockServer}.
 */
class EasyLockAspectTests {

	@Test
	void acquireReleaseAndExceptionalReleaseKeepNoLockBehind() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			AspectLockServer server = context.getBean("defaultLockServer", AspectLockServer.class);
			BusinessService service = context.getBean(BusinessService.class);
			assertThat(service.locked()).isEqualTo("ok");
			assertThat(target(service).sawLock).isTrue();
			assertThat(server.isLocked("critical")).isFalse();
			assertThatThrownBy(service::failing).isInstanceOf(IllegalStateException.class).hasMessage("business");
			assertThat(server.isLocked("failure")).isFalse();
		}
	}

	@Test
	void failedAcquisitionIsFailClosedAndNeverEntersBusinessMethod() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			AspectLockServer server = context.getBean("defaultLockServer", AspectLockServer.class);
			BusinessService service = context.getBean(BusinessService.class);
			try (ExternalLock external = ExternalLock.acquire(server, "denied")) {
				assertThatThrownBy(service::denied).isInstanceOf(LockNotAcquiredException.class)
					.extracting((ex) -> ((LockNotAcquiredException) ex).getLockName())
					.isEqualTo("denied");
				assertThat(target(service).deniedInvocations).isZero();
			}
		}
	}

	@Test
	void spelSupportsParameterNamesAndPositionalArguments() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			AspectLockServer server = context.getBean("defaultLockServer", AspectLockServer.class);
			BusinessService service = context.getBean(BusinessService.class);
			service.byParameterName("A-42");
			assertThat(server.isLocked("order:A-42")).isFalse();
			assertThat(target(service).observedKeys).contains("order:A-42");
			service.byPosition("B-7");
			assertThat(target(service).observedKeys).contains("position:B-7");
		}
	}

	@Test
	void selfInvocationBypassesTheProxyAsDocumented() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			AspectLockServer server = context.getBean("defaultLockServer", AspectLockServer.class);
			BusinessService service = context.getBean(BusinessService.class);
			service.selfInvoke();
			assertThat(target(service).selfInvocations).isEqualTo(1);
			assertThat(target(service).selfSawLock).isFalse();
			assertThat(server.isLocked("self")).isFalse();
		}
	}

	@Test
	void lockAdvisorRunsOutsideTheTransactionAdvisor() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			AspectLockServer server = context.getBean("defaultLockServer", AspectLockServer.class);
			BusinessService service = context.getBean(BusinessService.class);
			RecordingTransactionManager transactions = context.getBean(RecordingTransactionManager.class);
			service.transactional();
			assertThat(transactions.events).containsExactly("begin:locked=true", "commit:locked=true");
			assertThat(target(service).transactionEvents).containsExactly("business:locked=true");
			assertThat(server.isLocked("transaction")).isFalse();
		}
	}

	@Test
	void defaultAndNamedInstancesAreResolvedAndUnknownNamesFailFast() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			AspectLockServer defaultServer = context.getBean("defaultLockServer", AspectLockServer.class);
			AspectLockServer ordersServer = context.getBean("ordersLockServer", AspectLockServer.class);
			BusinessService service = context.getBean(BusinessService.class);
			service.defaultInstance();
			assertThat(target(service).defaultSawLock).isTrue();
			service.namedInstance();
			assertThat(target(service).namedSawLock).isTrue();
			assertThat(ordersServer.isLocked("named")).isFalse();
			assertThat(defaultServer.isLocked("named")).isFalse();
			assertThatThrownBy(service::unknownInstance).isInstanceOf(EasyRedisConfigurationException.class)
				.hasMessageContaining("ER-CFG-009")
				.hasMessageContaining("missing");
			assertThat(target(service).unknownInvocations).isZero();
		}
	}

	@Test
	void customFailureHandlerReplacesTheFailedInvocation() {
		try (AnnotationConfigApplicationContext context = openContext(HandlerConfiguration.class)) {
			AspectLockServer server = context.getBean("defaultLockServer", AspectLockServer.class);
			BusinessService service = context.getBean(BusinessService.class);
			RecordingFailureHandler handler = context.getBean(RecordingFailureHandler.class);
			try (ExternalLock external = ExternalLock.acquire(server, "handled")) {
				assertThat(service.handled()).isEqualTo("degraded:handled");
				assertThat(target(service).handledInvocations).isZero();
				assertThat(handler.contexts).hasSize(1);
				assertThat(handler.contexts.get(0).getInstanceName()).isEqualTo("default");
				assertThat(handler.contexts.get(0).getLockName()).isEqualTo("handled");
			}
		}
	}

	@Test
	void failOpenExplicitlyProceedsWhileAnotherOwnerHoldsTheLock() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			AspectLockServer server = context.getBean("defaultLockServer", AspectLockServer.class);
			BusinessService service = context.getBean(BusinessService.class);
			try (ExternalLock external = ExternalLock.acquire(server, "open")) {
				assertThat(service.failOpen()).isEqualTo("open");
				assertThat(target(service).failOpenInvocations).isEqualTo(1);
				assertThat(target(service).failOpenSawHeldByOther).isTrue();
			}
		}
	}

	@Test
	void nestedAnnotatedCallsReenterWithStableFencingAndBalancedCounts() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			AspectLockServer server = context.getBean("defaultLockServer", AspectLockServer.class);
			ReentrantOuterService outer = context.getBean(ReentrantOuterService.class);
			outer.outer();
			assertThat(target(outer).tokens).hasSize(2);
			assertThat(target(outer).tokens.get(0)).isPositive().isEqualTo(target(outer).tokens.get(1));
			assertThat(target(outer).holdCounts).containsExactly(1, 2, 1);
			assertThat(server.holdCount("reentrant")).isZero();
			assertThat(server.isLocked("reentrant")).isFalse();
		}
	}

	@SuppressWarnings("unchecked")
	private static <T> T target(T proxy) {
		if (!(proxy instanceof Advised)) {
			return proxy;
		}
		try {
			return (T) ((Advised) proxy).getTargetSource().getTarget();
		}
		catch (Exception ex) {
			throw new IllegalStateException("cannot access proxy target", ex);
		}
	}

	private static AnnotationConfigApplicationContext openContext(Class<?>... additional) {
		AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
		context.register(AspectConfiguration.class);
		if (additional.length > 0) {
			context.register(additional);
		}
		new EasyLockAutoProxyRegistrar().postProcessBeanDefinitionRegistry(context);
		context.refresh();
		return context;
	}

	@Configuration(proxyBeanMethods = false)
	static class AspectConfiguration {

		@Bean
		EasyLockInterceptor easyLockInterceptor() {
			return new EasyLockInterceptor();
		}

		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		EasyLockAdvisor easyLockAdvisor(EasyLockInterceptor interceptor) {
			return new EasyLockAdvisor(interceptor, -300);
		}

		@Bean
		EasyRedisRegistryConfig easyRedisRegistryConfig() {
			List<RedisNodeAddress> nodes = Arrays.asList(RedisNodeAddress.of("127.0.0.1", 6379));
			return EasyRedisRegistryConfig.of(
					Arrays.asList(EasyRedisInstanceConfig.builder("default", RedisMode.STANDALONE).nodes(nodes).build(),
							EasyRedisInstanceConfig.builder("orders", RedisMode.STANDALONE).nodes(nodes).build()),
					null);
		}

		@Bean
		AspectLockServer defaultLockServer() {
			return new AspectLockServer();
		}

		@Bean
		AspectLockServer ordersLockServer() {
			return new AspectLockServer();
		}

		@Bean(name = "easyRedisClient")
		EasyRedisClient defaultRedisClient(@Qualifier("defaultLockServer") AspectLockServer server) {
			return server.client();
		}

		@Bean(name = "ordersRedisClient")
		EasyRedisClient ordersRedisClient(@Qualifier("ordersLockServer") AspectLockServer server) {
			return server.client();
		}

		@Bean
		BusinessService businessService(@Qualifier("defaultLockServer") AspectLockServer defaultServer,
				@Qualifier("ordersLockServer") AspectLockServer ordersServer) {
			return new BusinessService(defaultServer, ordersServer);
		}

		@Bean
		ReentrantInnerService reentrantInnerService(@Qualifier("defaultLockServer") AspectLockServer server) {
			return new ReentrantInnerService(server);
		}

		@Bean
		ReentrantOuterService reentrantOuterService(ReentrantInnerService inner,
				@Qualifier("defaultLockServer") AspectLockServer server) {
			return new ReentrantOuterService(inner, server);
		}

		@Bean
		RecordingTransactionManager recordingTransactionManager(
				@Qualifier("defaultLockServer") AspectLockServer server) {
			return new RecordingTransactionManager(server);
		}

		@Bean
		TransactionInterceptor transactionInterceptor(RecordingTransactionManager transactionManager) {
			return new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource());
		}

		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		BeanFactoryTransactionAttributeSourceAdvisor transactionAdvisor(TransactionInterceptor interceptor) {
			BeanFactoryTransactionAttributeSourceAdvisor advisor = new BeanFactoryTransactionAttributeSourceAdvisor();
			advisor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
			advisor.setAdvice(interceptor);
			advisor.setOrder(0);
			return advisor;
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class HandlerConfiguration {

		@Bean
		RecordingFailureHandler recordingFailureHandler() {
			return new RecordingFailureHandler();
		}

	}

	static class BusinessService {

		private final AspectLockServer server;

		private final AspectLockServer ordersServer;

		final List<String> observedKeys = new ArrayList<>();

		final List<String> transactionEvents = new ArrayList<>();

		volatile boolean sawLock;

		volatile boolean selfSawLock;

		volatile boolean defaultSawLock;

		volatile boolean namedSawLock;

		volatile boolean failOpenSawHeldByOther;

		volatile int deniedInvocations;

		volatile int selfInvocations;

		volatile int unknownInvocations;

		volatile int handledInvocations;

		volatile int failOpenInvocations;

		BusinessService(AspectLockServer server, AspectLockServer ordersServer) {
			this.server = server;
			this.ordersServer = ordersServer;
		}

		@EasyLock(key = "'critical'", waitTime = "100ms")
		public String locked() {
			this.sawLock = this.server.isLocked("critical");
			return "ok";
		}

		@EasyLock(key = "'failure'", waitTime = "100ms")
		public void failing() {
			throw new IllegalStateException("business");
		}

		@EasyLock(key = "'denied'", waitTime = "20ms")
		public void denied() {
			this.deniedInvocations++;
		}

		@EasyLock(key = "'order:' + #id", waitTime = "100ms")
		public void byParameterName(String id) {
			this.observedKeys.add("order:" + id);
			assertThat(this.server.isLocked("order:" + id)).isTrue();
		}

		@EasyLock(key = "'position:' + #p0", waitTime = "100ms")
		public void byPosition(String id) {
			this.observedKeys.add("position:" + id);
			assertThat(this.server.isLocked("position:" + id)).isTrue();
		}

		public void selfInvoke() {
			selfLocked();
		}

		@EasyLock(key = "'self'", waitTime = "20ms")
		public void selfLocked() {
			this.selfInvocations++;
			this.selfSawLock = this.server.isLocked("self");
		}

		@Transactional
		@EasyLock(key = "'transaction'", waitTime = "100ms")
		public void transactional() {
			this.transactionEvents.add("business:locked=" + this.server.isLocked("transaction"));
		}

		@EasyLock(key = "'default'", waitTime = "100ms")
		public void defaultInstance() {
			this.defaultSawLock = this.server.isLocked("default");
		}

		@EasyLock(key = "'named'", instance = "orders", waitTime = "100ms")
		public void namedInstance() {
			this.namedSawLock = this.ordersServer.isLocked("named");
		}

		@EasyLock(key = "'unknown'", instance = "missing", waitTime = "20ms")
		public void unknownInstance() {
			this.unknownInvocations++;
		}

		@EasyLock(key = "'handled'", waitTime = "20ms")
		public String handled() {
			this.handledInvocations++;
			return "business";
		}

		@EasyLock(key = "'open'", waitTime = "20ms", failurePolicy = LockFailurePolicy.FAIL_OPEN)
		public String failOpen() {
			this.failOpenInvocations++;
			this.failOpenSawHeldByOther = this.server.isLocked("open");
			return "open";
		}

	}

	static class ReentrantInnerService {

		private final AspectLockServer server;

		private ReentrantOuterService outer;

		ReentrantInnerService(AspectLockServer server) {
			this.server = server;
		}

		void setOuter(ReentrantOuterService outer) {
			this.outer = outer;
		}

		@EasyLock(key = "'reentrant'", fencing = true, waitTime = "100ms")
		public void inner() {
			this.outer.tokens.add(this.server.fencingToken("reentrant"));
			this.outer.holdCounts.add(this.server.holdCount("reentrant"));
		}

	}

	static class ReentrantOuterService {

		private final ReentrantInnerService inner;

		private final AspectLockServer server;

		final List<Long> tokens = new ArrayList<>();

		final List<Integer> holdCounts = new ArrayList<>();

		ReentrantOuterService(ReentrantInnerService inner, AspectLockServer server) {
			this.inner = inner;
			this.server = server;
			inner.setOuter(this);
		}

		@EasyLock(key = "'reentrant'", fencing = true, waitTime = "100ms")
		public void outer() {
			this.tokens.add(this.server.fencingToken("reentrant"));
			this.holdCounts.add(this.server.holdCount("reentrant"));
			this.inner.inner();
			this.holdCounts.add(this.server.holdCount("reentrant"));
		}

	}

	static final class RecordingFailureHandler implements LockFailureHandler {

		final List<LockFailureContext> contexts = new CopyOnWriteArrayList<>();

		@Override
		public Object handle(LockFailureContext context) {
			this.contexts.add(context);
			return "degraded:" + context.getLockName();
		}

	}

	static final class RecordingTransactionManager implements PlatformTransactionManager {

		private final AspectLockServer server;

		final List<String> events = new ArrayList<>();

		RecordingTransactionManager(AspectLockServer server) {
			this.server = server;
		}

		@Override
		public TransactionStatus getTransaction(TransactionDefinition definition) {
			this.events.add("begin:locked=" + this.server.isLocked("transaction"));
			return new SimpleTransactionStatus();
		}

		@Override
		public void commit(TransactionStatus status) {
			this.events.add("commit:locked=" + this.server.isLocked("transaction"));
		}

		@Override
		public void rollback(TransactionStatus status) {
			this.events.add("rollback:locked=" + this.server.isLocked("transaction"));
		}

	}

	private static final class ExternalLock implements AutoCloseable {

		private final EasyRedisLock manager;

		private final LockHandle handle;

		private ExternalLock(EasyRedisLock manager, LockHandle handle) {
			this.manager = manager;
			this.handle = handle;
		}

		static ExternalLock acquire(AspectLockServer server, String name) {
			EasyRedisLock manager = EasyRedisLocks.create(server.client(), LockSettings.defaults());
			LockHandle handle = manager.tryAcquire(name, Duration.ofMillis(100))
				.orElseThrow(() -> new AssertionError("external acquisition failed"));
			return new ExternalLock(manager, handle);
		}

		@Override
		public void close() {
			this.handle.close();
			this.manager.close();
		}

	}

}

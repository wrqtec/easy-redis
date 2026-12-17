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

import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.idempotency.AlreadyCompletedException;
import io.github.easyredis.idempotency.IdempotencyClaim;
import io.github.easyredis.idempotency.IdempotencyCompletion;
import io.github.easyredis.idempotency.IdempotencyCompletionException;
import io.github.easyredis.idempotency.IdempotencyConflictException;
import io.github.easyredis.idempotency.IdempotencyFailurePolicy;
import io.github.easyredis.idempotency.IdempotencyPayloadCanonicalizer;
import io.github.easyredis.idempotency.IdempotencyProcessingException;
import io.github.easyredis.idempotency.IdempotencyRecord;
import io.github.easyredis.idempotency.IdempotencyRequest;
import io.github.easyredis.idempotency.IdempotencyResult;
import io.github.easyredis.idempotency.IdempotencySecretProvider;
import io.github.easyredis.idempotency.IdempotencyState;
import io.github.easyredis.idempotency.IdempotencyStore;
import io.github.easyredis.idempotency.IdempotencyUnknownException;
import io.github.easyredis.idempotency.Idempotent;
import org.junit.jupiter.api.Test;

import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Spring proxy behavior with a deterministic idempotency store boundary. */
class IdempotentAspectTests {

	@Test
	void resultAndNullReplayWithoutReenteringBusinessAndFingerprintMismatchFails() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			assertThat(context.containsBean(org.springframework.aop.config.AopConfigUtils.AUTO_PROXY_CREATOR_BEAN_NAME))
				.isTrue();
			assertThat(org.springframework.aop.support.AopUtils.isAopProxy(service))
				.as("service type %s", service.getClass())
				.isTrue();
			assertThat(service.cached("A")).isEqualTo("value:A");
			assertThat(service.cached("A")).isEqualTo("value:A");
			assertThat(target(service).cachedCalls.get()).isEqualTo(1);
			assertThatThrownBy(() -> service.cached("B")).isInstanceOf(IdempotencyConflictException.class);
			assertThat(target(service).cachedCalls.get()).isEqualTo(1);
			assertThat(service.nullResult()).isNull();
			assertThat(service.nullResult()).isNull();
			assertThat(target(service).nullCalls.get()).isEqualTo(1);
		}
	}

	@Test
	void completedWithoutResultAndConcurrentProcessingNeverEnterBusinessAgain() throws Exception {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			assertThat(service.done()).isEqualTo("done");
			assertThatThrownBy(service::done).isInstanceOf(AlreadyCompletedException.class);
			assertThat(target(service).doneCalls.get()).isEqualTo(1);
			ExecutorService executor = Executors.newSingleThreadExecutor();
			try {
				Future<String> first = executor.submit(service::shared);
				assertThat(target(service).entered.await(2, TimeUnit.SECONDS)).isTrue();
				assertThatThrownBy(service::shared).isInstanceOf(IdempotencyProcessingException.class);
				target(service).release.countDown();
				assertThat(first.get(2, TimeUnit.SECONDS)).isEqualTo("shared");
				assertThat(target(service).sharedCalls.get()).isEqualTo(1);
			}
			finally {
				target(service).release.countDown();
				executor.shutdownNow();
			}
		}
	}

	@Test
	void oversizedResultFailsUnknownInsteadOfSilentlyDroppingResult() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			assertThatThrownBy(service::tooLarge).isInstanceOf(IdempotencyUnknownException.class);
			assertThat(context.getBean(InMemoryStore.class).find("large").get().getState())
				.isEqualTo(IdempotencyState.PROCESSING);
		}
	}

	@Test
	void rollbackRetainsByDefaultAndExplicitReleaseDeletesPlaceholder() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			InMemoryStore store = context.getBean(InMemoryStore.class);
			assertThatThrownBy(service::retainRollback).isInstanceOf(IllegalStateException.class);
			assertThat(store.find("retain")).isPresent();
			assertThatThrownBy(service::releaseRollback).isInstanceOf(IllegalStateException.class);
			assertThat(store.find("release")).isEmpty();
			assertThat(context.getBean(IdempotentAdvisor.class).getOrder()).isEqualTo(-200);
		}
	}

	@Test
	void joinedOuterTransactionReturnsProcessingAndCommitsSuccessAtOuterBoundary() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			InMemoryStore store = context.getBean(InMemoryStore.class);
			TransactionTemplate outer = new TransactionTemplate(context.getBean(TestTransactionManager.class));
			String result = outer.execute(status -> {
				String value = service.done();
				assertThat(store.find("done").get().getState()).isEqualTo(IdempotencyState.PROCESSING);
				return value;
			});
			assertThat(result).isEqualTo("done");
			assertThat(store.find("done").get().getState()).isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
			assertThat(target(service).doneCalls).hasValue(1);
		}
	}

	@Test
	void outerRollbackNeverWritesSuccess() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			InMemoryStore store = context.getBean(InMemoryStore.class);
			TransactionTemplate outer = new TransactionTemplate(context.getBean(TestTransactionManager.class));
			outer.executeWithoutResult(status -> {
				assertThat(service.done()).isEqualTo("done");
				status.setRollbackOnly();
			});
			assertThat(store.find("done").get().getState()).isEqualTo(IdempotencyState.PROCESSING);
			assertThat(target(service).doneCalls).hasValue(1);
		}
	}

	@Test
	void outerCommitFailureDoesNotRunAfterCommit() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			InMemoryStore store = context.getBean(InMemoryStore.class);
			TestTransactionManager manager = context.getBean(TestTransactionManager.class);
			RuntimeException commitFailure = new IllegalStateException("database commit failed");
			manager.commitFailure = commitFailure;
			TransactionTemplate outer = new TransactionTemplate(manager);
			assertThatThrownBy(() -> outer.execute(status -> service.done())).isSameAs(commitFailure);
			assertThat(store.find("done").get().getState()).isEqualTo(IdempotencyState.PROCESSING);
			assertThat(target(service).doneCalls).hasValue(1);
		}
	}

	@Test
	void outerAfterCommitFailureSurfacesUnknownAtCommitBoundary() {
		try (AnnotationConfigApplicationContext context = openContext()) {
			BusinessService service = context.getBean(BusinessService.class);
			InMemoryStore store = context.getBean(InMemoryStore.class);
			store.completionFailure = new IdempotencyCompletionException("completion storage failed");
			TransactionTemplate outer = new TransactionTemplate(context.getBean(TestTransactionManager.class));
			assertThatThrownBy(() -> outer.execute(status -> service.done())).isInstanceOfSatisfying(
					IdempotencyUnknownException.class,
					ex -> assertThat(ex.getCause()).isSameAs(store.completionFailure));
			assertThat(store.find("done").get().getState()).isEqualTo(IdempotencyState.PROCESSING);
			assertThat(target(service).doneCalls).hasValue(1);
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

	private static AnnotationConfigApplicationContext openContext() {
		AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
		context.register(AspectConfiguration.class);
		new IdempotentAutoProxyRegistrar().postProcessBeanDefinitionRegistry(context);
		context.refresh();
		return context;
	}

	@Configuration(proxyBeanMethods = false)
	static class AspectConfiguration {

		@Bean
		EasyRedisRegistryConfig easyRedisRegistryConfig() {
			RedisNodeAddress node = RedisNodeAddress.of("127.0.0.1", 6379);
			return EasyRedisRegistryConfig
				.of(Arrays.asList(EasyRedisInstanceConfig.builder("default", RedisMode.STANDALONE)
					.nodes(Arrays.asList(node))
					.build()), null);
		}

		@Bean(name = "default")
		EasyRedisClient easyRedisClient() {
			return (EasyRedisClient) Proxy.newProxyInstance(EasyRedisClient.class.getClassLoader(),
					new Class<?>[] { EasyRedisClient.class }, (proxy, method, args) -> {
						if ("getInstanceName".equals(method.getName())) {
							return "default";
						}
						if ("toString".equals(method.getName())) {
							return "idempotency-test-client";
						}
						return null;
					});
		}

		@Bean
		InMemoryStore inMemoryStore() {
			return new InMemoryStore();
		}

		@Bean
		IdempotentInterceptor idempotentInterceptor(EasyRedisRegistryConfig config, InMemoryStore store) {
			return new IdempotentInterceptor(config, new EasyRedisIdempotencyProperties(), client -> store);
		}

		@Bean
		@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
		IdempotentAdvisor idempotentAdvisor(IdempotentInterceptor interceptor) {
			return new IdempotentAdvisor(interceptor, -200);
		}

		@Bean
		TestTransactionManager transactionManager() {
			return new TestTransactionManager();
		}

		@Bean
		IdempotencySecretProvider idempotencySecretProvider() {
			byte[] secret = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
			return instance -> secret.clone();
		}

		@Bean
		IdempotencyPayloadCanonicalizer idempotencyPayloadCanonicalizer() {
			return (method, arguments) -> Arrays.toString(arguments).getBytes(StandardCharsets.UTF_8);
		}

		@Bean
		EasyRedisSerializer textSerializer() {
			return new EasyRedisSerializer() {
				@Override
				public String serializerId() {
					return "text";
				}

				@Override
				public byte[] serialize(Object obj) {
					return obj.toString().getBytes(StandardCharsets.UTF_8);
				}

				@Override
				@SuppressWarnings("unchecked")
				public <T> T deserialize(byte[] bytes, Type type) {
					return (T) new String(bytes, StandardCharsets.UTF_8);
				}
			};
		}

		@Bean
		BusinessService businessService() {
			return new BusinessService();
		}

	}

	static class BusinessService {

		private final AtomicInteger cachedCalls = new AtomicInteger();

		private final AtomicInteger nullCalls = new AtomicInteger();

		private final AtomicInteger doneCalls = new AtomicInteger();

		private final AtomicInteger sharedCalls = new AtomicInteger();

		private final CountDownLatch entered = new CountDownLatch(1);

		private final CountDownLatch release = new CountDownLatch(1);

		@Idempotent(key = "'cached'", cacheResult = true, serializer = "text")
		public String cached(String value) {
			this.cachedCalls.incrementAndGet();
			return "value:" + value;
		}

		@Idempotent(key = "'null'", cacheResult = true, serializer = "text")
		public String nullResult() {
			this.nullCalls.incrementAndGet();
			return null;
		}

		@Idempotent(key = "'large'", cacheResult = true, maxResultBytes = 2, serializer = "text")
		public String tooLarge() {
			return "large";
		}

		@Idempotent(key = "'done'")
		public String done() {
			this.doneCalls.incrementAndGet();
			return "done";
		}

		@Idempotent(key = "'shared'")
		public String shared() {
			this.sharedCalls.incrementAndGet();
			this.entered.countDown();
			try {
				if (!this.release.await(2, TimeUnit.SECONDS)) {
					throw new IllegalStateException("shared release timed out");
				}
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			return "shared";
		}

		@Idempotent(key = "'retain'")
		public String retainRollback() {
			throw new IllegalStateException("retain");
		}

		@Idempotent(key = "'release'", failurePolicy = IdempotencyFailurePolicy.RELEASE)
		public String releaseRollback() {
			throw new IllegalStateException("release");
		}

	}

	static final class InMemoryStore implements IdempotencyStore {

		private final Map<String, IdempotencyRecord> records = new ConcurrentHashMap<>();

		private final Map<String, IdempotencyResult> results = new ConcurrentHashMap<>();

		private RuntimeException completionFailure;

		@Override
		public synchronized IdempotencyClaim acquire(IdempotencyRequest request) {
			IdempotencyRecord current = this.records.get(request.getKey());
			if (current != null) {
				if (!current.getFingerprint().equals(request.getFingerprint())) {
					throw new IdempotencyConflictException("different fingerprint");
				}
				return new IdempotencyClaim(false, current);
			}
			IdempotencyRecord created = record(request, IdempotencyState.PROCESSING,
					Instant.now().plus(request.getProcessingTimeout()));
			this.records.put(request.getKey(), created);
			return new IdempotencyClaim(true, created);
		}

		@Override
		public synchronized IdempotencyRecord complete(IdempotencyCompletion completion) {
			if (this.completionFailure != null) {
				throw this.completionFailure;
			}
			IdempotencyRequest request = completion.getRequest();
			IdempotencyRecord current = this.records.get(request.getKey());
			if (current.getState() != IdempotencyState.PROCESSING) {
				return current;
			}
			IdempotencyState state = completion.hasResult() ? IdempotencyState.SUCCESS_WITH_RESULT
					: IdempotencyState.SUCCESS_WITHOUT_RESULT;
			IdempotencyRecord completed = record(request, state, null);
			this.records.put(request.getKey(), completed);
			if (completion.hasResult()) {
				this.results.put(request.getKey(),
						new IdempotencyResult(completion.getSerializerId().get(), completion.getResult().get()));
			}
			return completed;
		}

		@Override
		public Optional<IdempotencyRecord> find(String key) {
			return Optional.ofNullable(this.records.get(key));
		}

		@Override
		public Optional<IdempotencyResult> findResult(String key) {
			return Optional.ofNullable(this.results.get(key));
		}

		@Override
		public synchronized boolean release(IdempotencyRequest request) {
			IdempotencyRecord current = this.records.get(request.getKey());
			if (current == null || current.getState() != IdempotencyState.PROCESSING
					|| !current.getOwnerToken().equals(request.getOwnerToken())
					|| current.getGeneration() != request.getGeneration()) {
				return false;
			}
			this.records.remove(request.getKey());
			this.results.remove(request.getKey());
			return true;
		}

		@Override
		public boolean reconcileSuccess(IdempotencyRecord expected) {
			return false;
		}

		@Override
		public boolean discardUnknown(IdempotencyRecord expected) {
			return false;
		}

		@Override
		public String getInstanceName() {
			return "default";
		}

		@Override
		public void close() {
		}

		private static IdempotencyRecord record(IdempotencyRequest request, IdempotencyState state, Instant until) {
			return new IdempotencyRecord(request.getKey(), state, request.getOwnerToken(), request.getGeneration(),
					request.getFingerprint(), until, Instant.now());
		}

	}

	static final class TestTransactionManager extends AbstractPlatformTransactionManager {

		private static final long serialVersionUID = 1L;

		private RuntimeException commitFailure;

		private final Object transaction = new Object();

		private boolean active;

		@Override
		protected Object doGetTransaction() {
			return this.transaction;
		}

		@Override
		protected boolean isExistingTransaction(Object transaction) {
			return this.active;
		}

		@Override
		protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
			this.active = true;
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
			this.active = false;
			if (this.commitFailure != null) {
				throw this.commitFailure;
			}
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
			this.active = false;
		}

	}

}

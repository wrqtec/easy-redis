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
package io.github.easyredis.idempotency;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Redis contract shared by standalone and clustered store tests. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class IdempotencyStoreContract {

	private static final HmacSha256RequestFingerprint FINGERPRINTS = new HmacSha256RequestFingerprint(
			"0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

	private RedisTestEnvironment environment;

	private DefaultClientResources lettuceResources;

	private LettuceConnectionFactory factory;

	private DefaultEasyRedisClient client;

	private IdempotencyStore store;

	protected abstract RedisDeploymentMode deploymentMode();

	@BeforeAll
	void start() {
		this.environment = RedisTestEnvironment.start(RedisTestConfig.builder(deploymentMode()).build());
		RedisTopology topology = this.environment.getTopology();
		this.lettuceResources = (DefaultClientResources) DefaultClientResources.builder()
			.socketAddressResolver(new TopologySocketAddressResolver(topology))
			.build();
		RedisMode mode = RedisMode.valueOf(topology.getMode().name());
		List<RedisNodeAddress> nodes = topology.getNodes(RedisNodeRole.MASTER).stream().map((node) -> {
			RedisEndpoint endpoint = node.getClientEndpoint();
			return RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort());
		}).collect(Collectors.toList());
		EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder("idempotency-it", mode)
			.nodes(nodes)
			.commandTimeout(Duration.ofSeconds(5));
		if (mode == RedisMode.CLUSTER) {
			builder.cluster(ClusterSettings.defaults());
		}
		EasyRedisInstanceConfig config = builder.build();
		this.factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(this.lettuceResources));
		this.client = new DefaultEasyRedisClient(this.factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
				new WorkScopeManager(config.getName()), new BackpressureGuard(config.getCapacity(), config.getName()),
				RetrySettings.defaults(), new BigKeyWarningListener() {
				});
		this.factory.validate();
		this.store = IdempotencyStores.create(this.client);
	}

	@AfterAll
	void stop() {
		if (this.store != null) {
			this.store.close();
		}
		if (this.client != null) {
			this.client.close();
		}
		if (this.factory != null) {
			this.factory.close();
		}
		if (this.lettuceResources != null) {
			this.lettuceResources.shutdown();
		}
		if (this.environment != null) {
			this.environment.close();
		}
	}

	@Test
	void concurrentAcquireHasOneOwnerAndDifferentFingerprintIsRejected() throws Exception {
		String key = "{idem:concurrent}.order";
		IdempotencyFingerprint fingerprint = fingerprint(key, "amount=10");
		int contenders = 12;
		ExecutorService executor = Executors.newFixedThreadPool(contenders);
		CountDownLatch ready = new CountDownLatch(contenders);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Boolean>> results = new ArrayList<>();
		try {
			for (int index = 0; index < contenders; index++) {
				IdempotencyRequest request = IdempotencyRequest.newRequest(key, fingerprint, Duration.ofSeconds(10),
						Duration.ofSeconds(20));
				results.add(executor.submit(() -> {
					ready.countDown();
					start.await(5, TimeUnit.SECONDS);
					return this.store.acquire(request).isAcquired();
				}));
			}
			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			int acquired = 0;
			for (Future<Boolean> result : results) {
				if (result.get(10, TimeUnit.SECONDS)) {
					acquired++;
				}
			}
			assertThat(acquired).isEqualTo(1);
			IdempotencyRequest other = IdempotencyRequest.newRequest(key, fingerprint(key, "amount=11"),
					Duration.ofSeconds(10), Duration.ofSeconds(20));
			assertThatThrownBy(() -> this.store.acquire(other)).isInstanceOf(IdempotencyConflictException.class);
		}
		finally {
			start.countDown();
			executor.shutdownNow();
			assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
		}
	}

	@Test
	void processingLeaseExpiresToUnknownWithoutDeletingRecord() throws Exception {
		String key = "{idem:lease}.order";
		IdempotencyRequest request = request(key, Duration.ofMillis(120), Duration.ofSeconds(2));
		assertThat(this.store.acquire(request).isAcquired()).isTrue();
		Thread.sleep(180);
		IdempotencyRecord expired = this.store.find(key).orElseThrow(AssertionError::new);
		assertThat(expired.getState()).isEqualTo(IdempotencyState.EXPIRED_UNKNOWN);
		assertThat(expired.getGeneration()).isEqualTo(request.getGeneration());
		IdempotencyClaim repeated = this.store.acquire(request);
		assertThat(repeated.isAcquired()).isFalse();
		assertThat(repeated.getRecord().getState()).isEqualTo(IdempotencyState.EXPIRED_UNKNOWN);
		assertThatThrownBy(() -> this.store.complete(IdempotencyCompletion.withoutResult(request)))
			.isInstanceOf(IdempotencyCompletionException.class);
	}

	@Test
	void resultTtlRecordRetentionAndProcessingLeaseAreIndependent() throws Exception {
		String key = "{idem:ttl}.order";
		IdempotencyRequest request = request(key, Duration.ofMillis(100), Duration.ofMillis(700));
		this.store.acquire(request);
		IdempotencyCompletion completion = IdempotencyCompletion.withResult(request,
				"result".getBytes(StandardCharsets.UTF_8), "text", Duration.ofMillis(120));
		assertThat(this.store.complete(completion).getState()).isEqualTo(IdempotencyState.SUCCESS_WITH_RESULT);
		assertThat(this.store.find(key).orElseThrow(AssertionError::new).getState())
			.isEqualTo(IdempotencyState.SUCCESS_WITH_RESULT);
		IdempotencyResult stored = this.store.findResult(key).orElseThrow(AssertionError::new);
		assertThat(stored.getSerializerId()).isEqualTo("text");
		assertThat(stored.getPayload()).isEqualTo("result".getBytes(StandardCharsets.UTF_8));
		Thread.sleep(180);
		assertThat(this.store.findResult(key)).isEmpty();
		assertThat(this.store.find(key).orElseThrow(AssertionError::new).getState())
			.isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
		assertThat(this.store.complete(completion).getState()).isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
		Thread.sleep(800);
		assertThat(this.store.find(key)).isEmpty();
	}

	@Test
	void completionIsOwnerGenerationAndStateChecked() {
		String key = "{idem:cas}.order";
		IdempotencyRequest request = request(key, Duration.ofSeconds(2), Duration.ofSeconds(5));
		this.store.acquire(request);
		IdempotencyRequest wrongGeneration = IdempotencyRequest.builder(key, request.getFingerprint())
			.ownerToken(request.getOwnerToken())
			.generation(2)
			.processingTimeout(request.getProcessingTimeout())
			.recordRetention(request.getRecordRetention())
			.build();
		assertThatThrownBy(() -> this.store.complete(IdempotencyCompletion.withoutResult(wrongGeneration)))
			.isInstanceOf(IdempotencyCompletionException.class);
		assertThat(this.store.complete(IdempotencyCompletion.withoutResult(request)).getState())
			.isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
		assertThat(this.store.complete(IdempotencyCompletion.withoutResult(request)).getState())
			.isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
	}

	@Test
	void newProcessingRecordClearsAnOrphanedResult() {
		String key = "{idem:orphan}.order";
		IdempotencyRequest first = request(key, Duration.ofSeconds(2), Duration.ofSeconds(10));
		this.store.acquire(first);
		this.store.complete(IdempotencyCompletion.withResult(first, "old".getBytes(StandardCharsets.UTF_8), "text",
				Duration.ofSeconds(10)));
		this.client.keys().delete(key + ":easyredis:idem:record");
		assertThat(this.client.hash().get(key + ":easyredis:idem:result", "payload", String.class)).isNotNull();
		IdempotencyRequest second = IdempotencyRequest.newRequest(key, fingerprint(key, "new-payload"),
				Duration.ofSeconds(2), Duration.ofSeconds(10));
		assertThat(this.store.acquire(second).isAcquired()).isTrue();
		assertThat(this.client.hash().get(key + ":easyredis:idem:result", "payload", String.class)).isNull();
		assertThatThrownBy(() -> this.store.complete(IdempotencyCompletion.withoutResult(first)))
			.isInstanceOf(IdempotencyCompletionException.class);
	}

	@Test
	void rollbackReleaseDeletesOnlyMatchingProcessingRecord() {
		String key = "{idem:release}.order";
		IdempotencyRequest request = request(key, Duration.ofSeconds(2), Duration.ofSeconds(5));
		this.store.acquire(request);
		IdempotencyRequest other = IdempotencyRequest.newRequest(key, fingerprint(key, "other"), Duration.ofSeconds(2),
				Duration.ofSeconds(5));
		assertThat(this.store.release(other)).isFalse();
		assertThat(this.store.find(key)).isPresent();
		assertThat(this.store.release(request)).isTrue();
		assertThat(this.store.find(key)).isEmpty();
		assertThat(this.store.findResult(key)).isEmpty();
	}

	@Test
	void executorCommitsSuccessAfterBusinessReturns() throws Exception {
		String key = "{idem:executor-commit}.order";
		IdempotencyRequest request = request(key, Duration.ofSeconds(1), Duration.ofSeconds(2));
		IdempotencyExecution<String> execution = new IdempotencyExecutor(this.store).execute(request,
				IdempotencyTransactions.direct(), () -> "committed");
		assertThat(execution.isExecuted()).isTrue();
		assertThat(execution.getBusinessResult()).contains("committed");
		assertThat(execution.getRecord().getState()).isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
		assertThat(this.store.find(key).get().getState()).isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
	}

	@Test
	void rollbackLeavesProcessingForReconciliation() throws Exception {
		String key = "{idem:executor-rollback}.order";
		IdempotencyRequest request = request(key, Duration.ofSeconds(1), Duration.ofSeconds(2));
		Exception business = new Exception("rollback");
		assertThatThrownBy(
				() -> new IdempotencyExecutor(this.store).execute(request, IdempotencyTransactions.direct(), () -> {
					throw business;
				}))
			.isSameAs(business);
		assertThat(this.store.find(key).get().getState()).isEqualTo(IdempotencyState.PROCESSING);
	}

	@Test
	void unknownCanBeQueriedAndReconciledOnlyWithExactRecord() throws Exception {
		String key = "{idem:reconcile}.order";
		IdempotencyRequest request = request(key, Duration.ofMillis(100), Duration.ofSeconds(3));
		this.store.acquire(request);
		Thread.sleep(150);
		IdempotencyRecord unknown = this.store.find(key).orElseThrow(AssertionError::new);
		assertThat(unknown.getState()).isEqualTo(IdempotencyState.EXPIRED_UNKNOWN);
		IdempotencyRecord stale = new IdempotencyRecord(key, IdempotencyState.EXPIRED_UNKNOWN, "another-owner",
				request.getGeneration() + 1, request.getFingerprint(), unknown.getProcessingUntil().orElse(null),
				unknown.getUpdatedAt());
		assertThat(this.store.reconcileSuccess(stale)).isFalse();
		assertThat(this.store.discardUnknown(stale)).isFalse();
		assertThat(this.store.reconcileSuccess(unknown)).isTrue();
		assertThat(this.store.find(key).get().getState()).isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
		assertThat(this.store.discardUnknown(unknown)).isFalse();

		String discardKey = "{idem:discard}.order";
		IdempotencyRequest discard = request(discardKey, Duration.ofMillis(100), Duration.ofSeconds(3));
		this.store.acquire(discard);
		Thread.sleep(150);
		IdempotencyRecord discardedUnknown = this.store.find(discardKey).orElseThrow(AssertionError::new);
		assertThat(this.store.discardUnknown(discardedUnknown)).isTrue();
		assertThat(this.store.find(discardKey)).isEmpty();
		assertThat(this.store.acquire(discard).isAcquired()).isTrue();
	}

	@Test
	void deferredAfterCommitReturnsProcessingSnapshotAndCommitsOnRealStore() throws Exception {
		String key = "{idem:deferred}.order";
		IdempotencyRequest request = request(key, Duration.ofSeconds(1), Duration.ofSeconds(3));
		AtomicReference<Runnable> afterCommit = new AtomicReference<>();
		IdempotencyTransactionOperations transactions = new IdempotencyTransactionOperations() {
			@Override
			public <T> T execute(IdempotencyTransactionCallback<T> callback) throws Exception {
				return callback.doInTransaction(afterCommit::set);
			}

			@Override
			public boolean isAfterCommitPending() {
				return true;
			}
		};
		IdempotencyExecution<String> execution = new IdempotencyExecutor(this.store).execute(request, transactions,
				() -> "committed");
		assertThat(execution.isExecuted()).isTrue();
		assertThat(execution.getBusinessResult()).contains("committed");
		assertThat(execution.getRecord().getState()).isEqualTo(IdempotencyState.PROCESSING);
		assertThat(this.store.find(key).get().getState()).isEqualTo(IdempotencyState.PROCESSING);
		afterCommit.get().run();
		assertThat(this.store.find(key).get().getState()).isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
		assertThat(this.store.findResult(key)).isEmpty();
	}

	@Test
	void lostStateDoesNotProveExactlyOnceAndBusinessUniquenessIsRequired() {
		String key = "{idem:lost}.order";
		IdempotencyRequest first = request(key, Duration.ofSeconds(1), Duration.ofSeconds(3));
		assertThat(this.store.acquire(first).isAcquired()).isTrue();
		this.client.keys().delete(key + ":easyredis:idem:record");
		IdempotencyRequest second = request(key, Duration.ofSeconds(1), Duration.ofSeconds(3));
		assertThat(this.store.acquire(second).isAcquired()).isTrue();
		assertThatThrownBy(() -> this.store.complete(IdempotencyCompletion.withoutResult(first)))
			.isInstanceOf(IdempotencyCompletionException.class);
	}

	private static IdempotencyRequest request(String key, Duration processing, Duration retention) {
		return IdempotencyRequest.newRequest(key, fingerprint(key, "payload"), processing, retention);
	}

	private static IdempotencyFingerprint fingerprint(String key, String payload) {
		return FINGERPRINTS.fingerprint("submit", key, "tenant", "subject", payload.getBytes(StandardCharsets.UTF_8));
	}

	private enum StringSerializer implements EasyRedisSerializer {

		INSTANCE;

		@Override
		public String serializerId() {
			return "idempotency-it-string";
		}

		@Override
		public byte[] serialize(Object obj) {
			return obj.toString().getBytes(StandardCharsets.UTF_8);
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T deserialize(byte[] bytes, Type type) {
			return bytes == null ? null : (T) new String(bytes, StandardCharsets.UTF_8);
		}

	}

	private static final class TopologySocketAddressResolver extends SocketAddressResolver {

		private final RedisTopology topology;

		private TopologySocketAddressResolver(RedisTopology topology) {
			this.topology = topology;
		}

		@Override
		public SocketAddress resolve(RedisURI uri) {
			try {
				RedisEndpoint endpoint = this.topology.addressResolver().resolve(uri.getHost(), uri.getPort());
				return new InetSocketAddress(endpoint.getHost(), endpoint.getPort());
			}
			catch (IllegalArgumentException ex) {
				return super.resolve(uri);
			}
		}

	}

}

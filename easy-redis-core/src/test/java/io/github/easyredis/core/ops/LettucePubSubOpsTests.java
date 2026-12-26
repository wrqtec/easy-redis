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
package io.github.easyredis.core.ops;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubListener;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettucePubSubOps}: IO-thread isolation, per-channel ordering, overflow
 * policies, listener failure isolation and lifecycle.
 */
class LettucePubSubOpsTests {

	private static final String INSTANCE = "test";

	private LettucePubSubOps ops;

	private WorkScopeManager scopeManager;

	@AfterEach
	void tearDown() {
		if (this.ops != null) {
			this.ops.close();
		}
		if (this.scopeManager != null) {
			this.scopeManager.stopAccepting();
		}
	}

	private static CapacitySettings capacity(int messagesPerListener, long queuedBytes) {
		return CapacitySettings.builder()
			.maxPubSubMessagesPerListener(messagesPerListener)
			.maxPubSubQueuedBytes(queuedBytes)
			.pubSubThreads(2)
			.build();
	}

	private static final class FakePubSubConnection {

		final List<String> controlCalls = new CopyOnWriteArrayList<>();

		final AtomicReferenceHolder<RedisPubSubListener<byte[], byte[]>> listener = new AtomicReferenceHolder<>();

		final AtomicBoolean open = new AtomicBoolean(true);

		final StatefulRedisPubSubConnection<byte[], byte[]> proxy;

		@SuppressWarnings("unchecked")
		FakePubSubConnection() {
			Object sync = Proxy.newProxyInstance(getClass().getClassLoader(),
					new Class<?>[] { io.lettuce.core.pubsub.api.sync.RedisPubSubCommands.class },
					(target, method, args) -> {
						this.controlCalls.add(method.getName());
						return null;
					});
			this.proxy = (StatefulRedisPubSubConnection<byte[], byte[]>) Proxy.newProxyInstance(
					getClass().getClassLoader(), new Class<?>[] { StatefulRedisPubSubConnection.class },
					(target, method, args) -> {
						switch (method.getName()) {
							case "addListener":
								this.listener.value = (RedisPubSubListener<byte[], byte[]>) args[0];
								return null;
							case "sync":
								return sync;
							case "isOpen":
								return this.open.get();
							case "close":
								this.open.set(false);
								return null;
							case "closeAsync":
								this.open.set(false);
								return CompletableFuture.completedFuture(null);
							case "getTimeout":
								return Duration.ofSeconds(60);
							case "setTimeout":
								return null;
							default:
								throw new UnsupportedOperationException("unexpected call " + method.getName());
						}
					});
		}

	}

	private static final class AtomicReferenceHolder<T> {

		volatile T value;

	}

	private FakePubSubConnection pubSubConnection;

	private final AtomicInteger pubSubConnectionCalls = new AtomicInteger();

	private EasyRedisConnectionFactory factory() {
		this.pubSubConnection = new FakePubSubConnection();
		StatefulRedisPubSubConnection<byte[], byte[]> pubsub = this.pubSubConnection.proxy;
		StatefulRedisConnection<byte[], byte[]> data = dataConnection();
		this.scopeManager = new WorkScopeManager(INSTANCE);
		return new EasyRedisConnectionFactory() {
			@Override
			public String getInstanceName() {
				return INSTANCE;
			}

			@Override
			public RedisMode getMode() {
				return RedisMode.STANDALONE;
			}

			@Override
			public StatefulConnection<byte[], byte[]> getConnection() {
				return data;
			}

			@Override
			public StatefulConnection<byte[], byte[]> getReadConnection() {
				return data;
			}

			@Override
			public StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
				LettucePubSubOpsTests.this.pubSubConnectionCalls.incrementAndGet();
				return pubsub;
			}

			@Override
			public BlockingCommandPool getBlockingCommandPool() {
				throw new UnsupportedOperationException();
			}

			@Override
			public BlockingCommandPool getPipelinePool() {
				throw new UnsupportedOperationException();
			}

			@Override
			public void validate() {
			}

			@Override
			public void close() {
			}
		};
	}

	private final List<String> publishCalls = new CopyOnWriteArrayList<>();

	@SuppressWarnings("unchecked")
	private StatefulRedisConnection<byte[], byte[]> dataConnection() {
		Object sync = Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { io.lettuce.core.api.sync.RedisCommands.class }, (target, method, args) -> {
					this.publishCalls.add(method.getName());
					if (method.getName().equals("publish")) {
						return 3L;
					}
					return null;
				});
		Object async = Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { io.lettuce.core.api.async.RedisAsyncCommands.class }, (target, method, args) -> {
					this.publishCalls.add("async:" + method.getName());
					if (method.getName().equals("publish")) {
						return OpsTestSupport.completedFuture(3L);
					}
					throw new UnsupportedOperationException("unexpected async call " + method.getName());
				});
		return (StatefulRedisConnection<byte[], byte[]>) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { StatefulRedisConnection.class }, (target, method, args) -> {
					switch (method.getName()) {
						case "sync":
							return sync;
						case "async":
							return async;
						case "isOpen":
							return true;
						case "close":
							return null;
						case "closeAsync":
							return CompletableFuture.completedFuture(null);
						case "getTimeout":
							return Duration.ofSeconds(60);
						case "setTimeout":
							return null;
						default:
							throw new UnsupportedOperationException("unexpected call " + method.getName());
					}
				});
	}

	private LettucePubSubOps newOps(CapacitySettings capacity, PubSubErrorHandler errorHandler) {
		EasyRedisConnectionFactory factory = factory();
		BackpressureGuard backpressure = new BackpressureGuard(CapacitySettings.defaults(), INSTANCE);
		LettuceCommandExecutor executor = new LettuceCommandExecutor(factory, backpressure, this.scopeManager,
				RetrySettings.defaults(), Duration.ofSeconds(5));
		this.ops = new LettucePubSubOps(factory, executor, OpsTestSupport.codec(), OpsTestSupport.stubSerializer(),
				capacity, errorHandler);
		return this.ops;
	}

	private void push(byte[] channel, String payload) {
		this.pubSubConnection.listener.value.message(channel, OpsTestSupport.bytes(payload));
	}

	@Test
	void deliversInOrderOnTheDispatchPool() throws Exception {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		CountDownLatch delivered = new CountDownLatch(3);
		List<String> payloads = new CopyOnWriteArrayList<>();
		List<String> threads = new CopyOnWriteArrayList<>();
		ops.subscribe("events", message -> {
			payloads.add(OpsTestSupport.string(message.getPayload()));
			threads.add(Thread.currentThread().getName());
			delivered.countDown();
		});
		byte[] encoded = OpsTestSupport.codec().encodeChannel("events");

		push(encoded, "m1");
		push(encoded, "m2");
		push(encoded, "m3");

		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(payloads).containsExactly("m1", "m2", "m3");
		assertThat(threads).allMatch(name -> name.contains("pubsub"));
		// The listener counts down before deliver() increments its successful-delivery
		// metric.
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (ops.getDeliveredMessageCount() < 3 && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertThat(ops.getDeliveredMessageCount()).isEqualTo(3);
	}

	@Test
	void slowListenerDoesNotBlockTheIoThread() throws Exception {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		CountDownLatch listenerStarted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CountDownLatch delivered = new CountDownLatch(2);
		ops.subscribe("events", message -> {
			listenerStarted.countDown();
			try {
				release.await(5, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			delivered.countDown();
		});
		byte[] encoded = OpsTestSupport.codec().encodeChannel("events");
		push(encoded, "m1");
		assertThat(listenerStarted.await(5, TimeUnit.SECONDS)).isTrue();

		long start = System.nanoTime();
		push(encoded, "m2");
		push(encoded, "m3");
		long elapsedMs = (System.nanoTime() - start) / 1_000_000;
		assertThat(elapsedMs).isLessThan(1000);

		release.countDown();
		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
	}

	@Test
	void dropNewestPolicyRejectsOverflowAndCountsIt() throws Exception {
		LettucePubSubOps ops = newOps(capacity(2, 1 << 20), (i, c, e) -> {
		});
		CountDownLatch listenerStarted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		List<String> payloads = new CopyOnWriteArrayList<>();
		ops.subscribe("events", message -> {
			payloads.add(OpsTestSupport.string(message.getPayload()));
			listenerStarted.countDown();
			try {
				release.await(5, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		});
		byte[] encoded = OpsTestSupport.codec().encodeChannel("events");
		push(encoded, "m1");
		assertThat(listenerStarted.await(5, TimeUnit.SECONDS)).isTrue();

		push(encoded, "m2");
		push(encoded, "m3");
		push(encoded, "m4");
		push(encoded, "m5");

		assertThat(ops.getDroppedNewestCount()).isEqualTo(2);
		release.countDown();
		assertThat(ops.getQueuedBytes()).isGreaterThanOrEqualTo(0);
	}

	@Test
	void dropOldestEvictsStaleMessagesAndKeepsTheNewest() throws Exception {
		LettucePubSubOps ops = newOps(capacity(2, 1 << 20), (i, c, e) -> {
		});
		CountDownLatch listenerStarted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CountDownLatch deliveredAll = new CountDownLatch(3);
		List<String> payloads = new CopyOnWriteArrayList<>();
		ops.subscribe("wakeups", message -> {
			payloads.add(OpsTestSupport.string(message.getPayload()));
			listenerStarted.countDown();
			try {
				release.await(5, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			deliveredAll.countDown();
		}, PubSubOverflowPolicy.DROP_OLDEST);
		byte[] encoded = OpsTestSupport.codec().encodeChannel("wakeups");
		push(encoded, "m1");
		assertThat(listenerStarted.await(5, TimeUnit.SECONDS)).isTrue();

		push(encoded, "m2");
		push(encoded, "m3");
		push(encoded, "m4");
		push(encoded, "m5");

		assertThat(ops.getDroppedOldestCount()).isEqualTo(2);
		release.countDown();
		assertThat(deliveredAll.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(payloads).containsExactly("m1", "m4", "m5");
	}

	@Test
	void callbackPolicyInvokesTheOverflowHandler() throws Exception {
		CountDownLatch handlerCalled = new CountDownLatch(2);
		LettucePubSubOps ops = newOps(capacity(1, 1 << 20), (i, c, e) -> {
		});
		CountDownLatch listenerStarted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ops.subscribe("invalidate", message -> {
			listenerStarted.countDown();
			try {
				release.await(5, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}, (instance, channel) -> handlerCalled.countDown());
		byte[] encoded = OpsTestSupport.codec().encodeChannel("invalidate");
		push(encoded, "m1");
		assertThat(listenerStarted.await(5, TimeUnit.SECONDS)).isTrue();

		push(encoded, "m2");
		push(encoded, "m3");
		push(encoded, "m4");

		assertThat(ops.getOverflowCallbackCount()).isEqualTo(2);
		release.countDown();
		assertThat(handlerCalled.await(5, TimeUnit.SECONDS)).isTrue();
	}

	@Test
	void listenerFailureIsIsolatedAndRoutedToTheErrorHandler() throws Exception {
		List<Throwable> errors = new CopyOnWriteArrayList<>();
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> errors.add(e));
		CountDownLatch delivered = new CountDownLatch(1);
		CountDownLatch failed = new CountDownLatch(1);
		AtomicInteger calls = new AtomicInteger();
		ops.subscribe("events", message -> {
			if (calls.incrementAndGet() == 1) {
				failed.countDown();
				throw new IllegalStateException("boom");
			}
			delivered.countDown();
		});
		byte[] encoded = OpsTestSupport.codec().encodeChannel("events");

		push(encoded, "m1");
		assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();
		push(encoded, "m2");
		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();

		assertThat(errors).hasSize(1);
		assertThat(errors.get(0)).hasMessageContaining("boom");
		assertThat(ops.getListenerErrorCount()).isEqualTo(1);
		// The listener counts down before deliver() increments its successful-delivery
		// metric.
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (ops.getDeliveredMessageCount() < 1 && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertThat(ops.getDeliveredMessageCount()).isEqualTo(1);
	}

	@Test
	void publishUsesTheChannelPrefixAndMasterConnection() {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		long receivers = ops.publish("events", "hello");

		assertThat(receivers).isEqualTo(3);
		assertThat(this.publishCalls).containsExactly("publish");
		assertThat(ops.async().publish("events", "hello")).succeedsWithin(Duration.ofSeconds(5)).isEqualTo(3L);
	}

	@Test
	void duplicateSubscriptionIsRejectedAndCloseUnsubscribes() {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		PubSubSubscription subscription = ops.subscribe("events", message -> {
		});
		assertThatIllegalStateException().isThrownBy(() -> ops.subscribe("events", message -> {
		}));

		subscription.close();
		subscription.close();
		assertThat(subscription.isActive()).isFalse();
		assertThat(this.pubSubConnection.controlCalls).contains("subscribe", "unsubscribe");
	}

	@Test
	void resubscribeAfterReconnectIsCounted() {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		ops.subscribe("events", message -> {
		});
		byte[] encoded = OpsTestSupport.codec().encodeChannel("events");
		this.pubSubConnection.listener.value.subscribed(encoded, 1);
		this.pubSubConnection.listener.value.subscribed(encoded, 1);

		assertThat(ops.getResubscribeCount()).isEqualTo(1);
	}

	@Test
	void patternSubscriptionDeliversTheActualChannel() throws Exception {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		CountDownLatch delivered = new CountDownLatch(1);
		List<PubSubMessage> messages = new CopyOnWriteArrayList<>();
		ops.psubscribe("user.*", message -> {
			messages.add(message);
			delivered.countDown();
		});
		byte[] encodedPattern = OpsTestSupport.codec().encodeChannel("user.*");
		byte[] actualChannel = OpsTestSupport.codec().encodeChannel("user.42");

		this.pubSubConnection.listener.value.message(encodedPattern, actualChannel, OpsTestSupport.bytes("hi"));

		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(messages).hasSize(1);
		PubSubMessage message = messages.get(0);
		assertThat(message.getChannel()).isEqualTo("user.42");
		assertThat(message.getPattern()).isEqualTo("user.*");
		assertThat(message.getPayload()).isEqualTo(OpsTestSupport.bytes("hi"));
		assertThat((String) message.payload(String.class)).isEqualTo("hi");
	}

	@Test
	void closedOpsRejectsNewSubscriptions() {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		ops.subscribe("events", message -> {
		});
		ops.close();
		assertThatIllegalStateException().isThrownBy(() -> ops.subscribe("other", message -> {
		}));
	}

	@Test
	void callbackPolicyRequiresAHandler() {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		assertThatThrownBy(() -> ops.subscribe("events", message -> {
		}, (PubSubOverflowHandler) null)).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("overflowHandler");
	}

	@Test
	void pubSubConnectionIsOpenedLazilyOnFirstUse() {
		LettucePubSubOps ops = newOps(capacity(16, 1 << 20), (i, c, e) -> {
		});
		// construction must not touch the pub/sub connection
		assertThat(this.pubSubConnectionCalls).hasValue(0);
		assertThat(ops.getActiveSubscriptionCount()).isZero();

		ops.subscribe("events", message -> {
		});

		assertThat(this.pubSubConnectionCalls).hasValue(1);
		assertThat(ops.getActiveSubscriptionCount()).isEqualTo(1);
		ops.subscribe("other", message -> {
		});
		// the opened connection is reused, not re-created per subscription
		assertThat(this.pubSubConnectionCalls).hasValue(1);
		assertThat(ops.getActiveSubscriptionCount()).isEqualTo(2);
	}

}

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
package io.github.easyredis.lock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LockWaiterRegistry}: shared subscriptions, bounded waiters, FIFO
 * wakeup, timed recheck, and cleanup (ER-203).
 */
class LockWaiterRegistryTests {

	private static LockWaiterRegistry newRegistry(PubSubStubs.StubPubSubOps pubSub, int maxWaiters) {
		LockSettings settings = LockSettings.builder()
			.maxWaiters(maxWaiters)
			.recheckInterval(Duration.ofMillis(50))
			.build();
		LockWaiterRegistry registry = new LockWaiterRegistry(settings);
		registry.setSubscriptionFactory(
				(lockName, dispatcher) -> pubSub.subscribe(LockWaiterRegistry.channelFor(lockName), dispatcher));
		return registry;
	}

	@Test
	void waitersOnSameLockShareOneSubscription() {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 10);
		LockWaiterRegistry.Waiter first = registry.register("order:1");
		LockWaiterRegistry.Waiter second = registry.register("order:1");
		String channel = LockWaiterRegistry.channelFor("order:1");
		assertThat(pubSub.subscriptionCount(channel)).isEqualTo(1);
		registry.deregister(first);
		assertThat(pubSub.subscriptionCount(channel)).isEqualTo(1);
		registry.deregister(second);
		assertThat(pubSub.subscriptionCount(channel)).isEqualTo(0);
		assertThat(registry.subscriptionCount()).isZero();
	}

	@Test
	void wakeupDeliversToHeadWaiterOnlyWithoutThunderingHerd() throws Exception {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 10);
		LockWaiterRegistry.Waiter first = registry.register("order:1");
		LockWaiterRegistry.Waiter second = registry.register("order:1");
		String channel = LockWaiterRegistry.channelFor("order:1");
		// one publication wakes exactly the head waiter
		pubSub.publish(channel, "order:1");
		assertThat(first.await(1_000)).isTrue();
		assertThat(second.await(10)).isFalse();
		registry.deregister(first);
		pubSub.publish(channel, "order:1");
		assertThat(second.await(1_000)).isTrue();
		registry.deregister(second);
	}

	@Test
	void timedRecheckWakesWaiterWithoutAnyPublication() throws Exception {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 10);
		LockWaiterRegistry.Waiter waiter = registry.register("order:1");
		long start = System.nanoTime();
		boolean woken = waiter.await(150);
		long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;
		assertThat(woken).isFalse();
		assertThat(elapsedMillis).isGreaterThanOrEqualTo(100);
		registry.deregister(waiter);
	}

	@Test
	void failedSubscriptionRollsBackWaiterRegistration() {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 1);
		AtomicInteger subscribeAttempts = new AtomicInteger();
		registry.setSubscriptionFactory((lockName, dispatcher) -> {
			if (subscribeAttempts.getAndIncrement() == 0) {
				throw new IllegalStateException("subscribe failed");
			}
			return pubSub.subscribe(LockWaiterRegistry.channelFor(lockName), dispatcher);
		});

		assertThatThrownBy(() -> registry.register("order:1")).isInstanceOf(IllegalStateException.class)
			.hasMessage("subscribe failed");
		assertThat(registry.waiterCount()).isZero();
		assertThat(registry.subscriptionCount()).isZero();
		assertThat(pubSub.totalSubscriptions()).isZero();

		LockWaiterRegistry.Waiter waiter = registry.register("order:1");
		assertThat(registry.waiterCount()).isEqualTo(1);
		assertThat(registry.subscriptionCount()).isEqualTo(1);
		registry.deregister(waiter);
		assertThat(registry.waiterCount()).isZero();
		assertThat(registry.subscriptionCount()).isZero();
		assertThat(pubSub.totalSubscriptions()).isZero();
		assertThat(subscribeAttempts).hasValue(2);
	}

	@Test
	void waiterBudgetIsEnforcedAndRecoveredAfterDeregistration() {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 2);
		LockWaiterRegistry.Waiter first = registry.register("order:1");
		LockWaiterRegistry.Waiter second = registry.register("order:2");
		assertThatThrownBy(() -> registry.register("order:3")).isInstanceOf(EasyRedisLockException.class)
			.hasMessageContaining("ER-LOCK-002");
		registry.deregister(first);
		LockWaiterRegistry.Waiter third = registry.register("order:3");
		registry.deregister(second);
		registry.deregister(third);
		assertThat(registry.waiterCount()).isZero();
	}

	@Test
	void requeueMovesWaiterToTailAfterFailedRetry() throws Exception {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 10);
		LockWaiterRegistry.Waiter first = registry.register("order:1");
		LockWaiterRegistry.Waiter second = registry.register("order:1");
		registry.requeue(first);
		registry.wakeOne("order:1");
		assertThat(second.await(1_000)).isTrue();
		assertThat(first.await(10)).isFalse();
		registry.deregister(first);
		registry.deregister(second);
	}

	@Test
	void subscriptionIsClosedExactlyOnceWhenLastWaiterLeaves() {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 10);
		List<LockWaiterRegistry.Waiter> waiters = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			waiters.add(registry.register("order:1"));
		}
		for (LockWaiterRegistry.Waiter waiter : waiters) {
			registry.deregister(waiter);
		}
		assertThat(pubSub.totalSubscriptions()).isZero();
		assertThat(registry.subscriptionCount()).isZero();
	}

	@Test
	void closeCancelsAllWaitersAndSubscriptions() {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 10);
		registry.register("order:1");
		registry.register("order:2");
		List<LockWaiterRegistry.Waiter> cancelled = registry.close();
		assertThat(cancelled).hasSize(2);
		assertThat(pubSub.totalSubscriptions()).isZero();
		assertThat(registry.waiterCount()).isZero();
		assertThatThrownBy(() -> registry.register("order:3")).isInstanceOf(EasyRedisLockException.class)
			.hasMessageContaining("ER-LOCK-007");
	}

	@Test
	void cancelledWaiterIsSkippedDuringDispatch() throws Exception {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 10);
		LockWaiterRegistry.Waiter first = registry.register("order:1");
		LockWaiterRegistry.Waiter second = registry.register("order:1");
		first.cancel();
		pubSub.publish(LockWaiterRegistry.channelFor("order:1"), "order:1");
		assertThat(second.await(1_000)).isTrue();
		registry.deregister(first);
		registry.deregister(second);
	}

	@Test
	void concurrentWaitersAreWokenOneAtATime() throws Exception {
		PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();
		LockWaiterRegistry registry = newRegistry(pubSub, 64);
		String channel = LockWaiterRegistry.channelFor("order:1");
		int waiterCount = 8;
		CountDownLatch ready = new CountDownLatch(waiterCount);
		AtomicInteger woken = new AtomicInteger();
		List<Thread> threads = new ArrayList<>();
		for (int i = 0; i < waiterCount; i++) {
			Thread thread = new Thread(() -> {
				LockWaiterRegistry.Waiter waiter = registry.register("order:1");
				ready.countDown();
				try {
					if (waiter.await(2_000)) {
						woken.incrementAndGet();
					}
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				finally {
					registry.deregister(waiter);
				}
			});
			threads.add(thread);
			thread.start();
		}
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		// a single publication must wake at most one waiter (no thundering herd)
		pubSub.publish(channel, "order:1");
		Thread.sleep(200);
		assertThat(woken.get()).isLessThanOrEqualTo(1);
		for (int i = 0; i < waiterCount; i++) {
			pubSub.publish(channel, "order:1");
		}
		for (Thread thread : threads) {
			thread.join(5_000);
		}
		assertThat(pubSub.totalSubscriptions()).isZero();
	}

	@Test
	void channelNameRoundTrips() {
		String channel = LockWaiterRegistry.channelFor("order:1");
		assertThat(LockWaiterRegistry.lockNameFromChannel(channel)).isEqualTo("order:1");
		assertThat(LockWaiterRegistry.lockNameFromChannel("other")).isNull();
	}

}

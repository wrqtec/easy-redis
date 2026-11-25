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
package io.github.easyredis.core.pubsub;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.pubsub.PubSubDispatcher.PubSubListener;
import io.github.easyredis.core.pubsub.PubSubDispatcher.PubSubSubscription;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link PubSubDispatcher}.
 *
 * @author Easy Redis contributors
 */
class PubSubDispatcherTests {

	@Test
	void deliversChannelMessagesInOrder() throws Exception {
		try (PubSubDispatcher dispatcher = new PubSubDispatcher()) {
			List<byte[]> received = new CopyOnWriteArrayList<>();
			CountDownLatch latch = new CountDownLatch(3);
			dispatcher.subscribeChannel("orders", (channel, message) -> {
				received.add(message);
				latch.countDown();
			});
			dispatcher.dispatch("orders", new byte[] { 1 });
			dispatcher.dispatch("orders", new byte[] { 2 });
			dispatcher.dispatch("other", new byte[] { 9 });
			dispatcher.dispatch("orders", new byte[] { 3 });
			assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
			assertThat(received).hasSize(3);
			assertThat(received.get(0)).containsExactly(1);
			assertThat(received.get(1)).containsExactly(2);
			assertThat(received.get(2)).containsExactly(3);
		}
	}

	@Test
	void listenerFailureSkipsThePoisonedMessageAndKeepsDelivering() throws Exception {
		try (PubSubDispatcher dispatcher = new PubSubDispatcher()) {
			List<byte[]> received = new CopyOnWriteArrayList<>();
			List<Throwable> failures = new CopyOnWriteArrayList<>();
			CountDownLatch latch = new CountDownLatch(2);
			PubSubListener faulty = new PubSubListener() {
				@Override
				public void onMessage(String channel, byte[] message) {
					if (message[0] == 2) {
						throw new IllegalStateException("poisoned message");
					}
					received.add(message);
					latch.countDown();
				}

				@Override
				public void onDeliveryError(String channel, Throwable failure) {
					failures.add(failure);
				}
			};
			dispatcher.subscribeChannel("orders", faulty);
			dispatcher.dispatch("orders", new byte[] { 1 });
			dispatcher.dispatch("orders", new byte[] { 2 });
			dispatcher.dispatch("orders", new byte[] { 3 });
			assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
			assertThat(received).hasSize(2);
			assertThat(received.get(0)).containsExactly(1);
			assertThat(received.get(1)).containsExactly(3);
			assertThat(failures).hasSize(1);
		}
	}

	@Test
	void throwingDropCallbackNeverHurtsDispatching() throws Exception {
		try (PubSubDispatcher dispatcher = new PubSubDispatcher(1)) {
			CountDownLatch block = new CountDownLatch(1);
			CountDownLatch started = new CountDownLatch(1);
			PubSubListener faulty = new PubSubListener() {
				@Override
				public void onMessage(String channel, byte[] message) {
					started.countDown();
					try {
						block.await(2, TimeUnit.SECONDS);
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					}
				}

				@Override
				public void onMessagesDropped(String channel, long totalDropped) {
					throw new IllegalStateException("faulty drop callback");
				}
			};
			dispatcher.subscribeChannel("hot", faulty);
			dispatcher.dispatch("hot", new byte[] { 0 });
			assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
			// fills the queue, then overflows it: the throwing callback is isolated
			for (int i = 0; i < 8; i++) {
				dispatcher.dispatch("hot", new byte[] { (byte) i });
			}
			block.countDown();
		}
	}

	@Test
	void patternSubscriptionsReceiveMatchingChannelsOnly() throws Exception {
		try (PubSubDispatcher dispatcher = new PubSubDispatcher()) {
			CountDownLatch latch = new CountDownLatch(2);
			List<String> channels = new CopyOnWriteArrayList<>();
			dispatcher.subscribePattern("orders.*", (channel, message) -> {
				channels.add(channel);
				latch.countDown();
			});
			dispatcher.dispatch("orders.created", new byte[] { 1 });
			dispatcher.dispatch("payments.created", new byte[] { 2 });
			dispatcher.dispatch("orders.shipped", new byte[] { 3 });
			assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
			assertThat(channels).containsExactly("orders.created", "orders.shipped");
		}
	}

	@Test
	void slowListenerDropsAreCountedAndReported() throws Exception {
		try (PubSubDispatcher dispatcher = new PubSubDispatcher(8)) {
			CountDownLatch block = new CountDownLatch(1);
			CountDownLatch firstMessage = new CountDownLatch(1);
			AtomicLong dropped = new AtomicLong();
			PubSubListener slow = new PubSubListener() {
				@Override
				public void onMessage(String channel, byte[] message) {
					firstMessage.countDown();
					try {
						block.await(2, TimeUnit.SECONDS);
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					}
				}

				@Override
				public void onMessagesDropped(String channel, long totalDropped) {
					dropped.set(totalDropped);
				}
			};
			dispatcher.subscribeChannel("hot", slow);
			dispatcher.dispatch("hot", new byte[] { 0 });
			assertThat(firstMessage.await(2, TimeUnit.SECONDS)).isTrue();
			for (int i = 0; i < 32; i++) {
				dispatcher.dispatch("hot", new byte[] { (byte) i });
			}
			assertThat(dropped.get()).isGreaterThan(0);
			block.countDown();
		}
	}

	@Test
	void unsubscribeStopsDelivery() throws Exception {
		try (PubSubDispatcher dispatcher = new PubSubDispatcher()) {
			CountDownLatch latch = new CountDownLatch(1);
			PubSubSubscription subscription = dispatcher.subscribeChannel("orders",
					(channel, message) -> latch.countDown());
			subscription.close();
			dispatcher.dispatch("orders", new byte[] { 1 });
			assertThat(latch.await(150, TimeUnit.MILLISECONDS)).isFalse();
		}
	}

	@Test
	void closeIsIdempotent() {
		PubSubDispatcher dispatcher = new PubSubDispatcher();
		dispatcher.close();
		dispatcher.close();
		dispatcher.dispatch("anything", new byte[] { 1 });
	}

	@Test
	void globMatchingFollowsRedisRules() {
		assertThat(PubSubDispatcher.matchesGlob("orders.*", "orders.created")).isTrue();
		assertThat(PubSubDispatcher.matchesGlob("orders.*", "orders")).isFalse();
		assertThat(PubSubDispatcher.matchesGlob("a?c", "abc")).isTrue();
		assertThat(PubSubDispatcher.matchesGlob("a?c", "ac")).isFalse();
		assertThat(PubSubDispatcher.matchesGlob("a[bc]d", "abd")).isTrue();
		assertThat(PubSubDispatcher.matchesGlob("a[bc]d", "acd")).isTrue();
		assertThat(PubSubDispatcher.matchesGlob("a[bc]d", "aed")).isFalse();
		assertThat(PubSubDispatcher.matchesGlob("a[b-d]f", "acf")).isTrue();
		assertThat(PubSubDispatcher.matchesGlob("a[^b]c", "abc")).isFalse();
		assertThat(PubSubDispatcher.matchesGlob("a[^b]c", "axc")).isTrue();
		assertThat(PubSubDispatcher.matchesGlob("exact", "exact")).isTrue();
		assertThat(PubSubDispatcher.matchesGlob("exact", "other")).isFalse();
	}

}

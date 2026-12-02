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

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.easyredis.core.ops.PubSubMessage;
import io.github.easyredis.core.ops.PubSubMessageListener;
import io.github.easyredis.core.ops.PubSubOps;
import io.github.easyredis.core.ops.PubSubOverflowHandler;
import io.github.easyredis.core.ops.PubSubOverflowPolicy;
import io.github.easyredis.core.ops.PubSubSubscription;

/**
 * In-memory {@link PubSubOps} stub: channels to listener lists, manual or automatic
 * delivery, exact subscription accounting for leak assertions.
 */
final class PubSubStubs {

	private PubSubStubs() {
	}

	/**
	 * Recording subscription.
	 */
	static final class StubSubscription implements PubSubSubscription {

		private final String channel;

		private final AtomicBoolean active = new AtomicBoolean(true);

		private final Runnable onClose;

		StubSubscription(String channel, Runnable onClose) {
			this.channel = channel;
			this.onClose = onClose;
		}

		@Override
		public String getChannel() {
			return this.channel;
		}

		@Override
		public boolean isActive() {
			return this.active.get();
		}

		@Override
		public void close() {
			if (this.active.compareAndSet(true, false)) {
				this.onClose.run();
			}
		}

	}

	/**
	 * The stub service.
	 */
	static final class StubPubSubOps implements PubSubOps {

		private final Map<String, List<PubSubMessageListener>> listeners = new ConcurrentHashMap<>();

		private final Map<String, AtomicInteger> subscriptionCounts = new ConcurrentHashMap<>();

		private final AtomicInteger publishCount = new AtomicInteger();

		private volatile boolean autoDeliver = true;

		void setAutoDeliver(boolean autoDeliver) {
			this.autoDeliver = autoDeliver;
		}

		int subscriptionCount(String channel) {
			AtomicInteger count = this.subscriptionCounts.get(channel);
			return (count != null) ? count.get() : 0;
		}

		int totalSubscriptions() {
			int total = 0;
			for (AtomicInteger count : this.subscriptionCounts.values()) {
				total += count.get();
			}
			return total;
		}

		int publishCount() {
			return this.publishCount.get();
		}

		@Override
		public long publish(String channel, Object value) {
			this.publishCount.incrementAndGet();
			List<PubSubMessageListener> targets = this.listeners.get(channel);
			if (targets == null || targets.isEmpty()) {
				return 0;
			}
			if (this.autoDeliver) {
				deliver(channel);
			}
			return targets.size();
		}

		/**
		 * Deliver a synthetic message to every listener of the channel. Delivery uses the
		 * registered listener directly; the message payload is not needed by the lock
		 * component (it re-checks state on wake).
		 * @param channel the channel
		 */
		void deliver(String channel) {
			List<PubSubMessageListener> targets = this.listeners.get(channel);
			if (targets == null) {
				return;
			}
			PubSubMessage message = newMessage(channel);
			for (PubSubMessageListener listener : targets) {
				listener.onMessage(message);
			}
		}

		private static PubSubMessage newMessage(String channel) {
			try {
				java.lang.reflect.Constructor<PubSubMessage> constructor = PubSubMessage.class.getDeclaredConstructor(
						String.class, String.class, String.class, byte[].class, java.util.function.BiFunction.class);
				constructor.setAccessible(true);
				return constructor.newInstance("test", channel, null, new byte[0], null);
			}
			catch (ReflectiveOperationException ex) {
				throw new IllegalStateException(ex);
			}
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener) {
			return doSubscribe(channel, listener);
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener,
				PubSubOverflowPolicy overflowPolicy) {
			return doSubscribe(channel, listener);
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener,
				PubSubOverflowHandler overflowHandler) {
			return doSubscribe(channel, listener);
		}

		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener) {
			return doSubscribe(pattern, listener);
		}

		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
				PubSubOverflowPolicy overflowPolicy) {
			return doSubscribe(pattern, listener);
		}

		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
				PubSubOverflowHandler overflowHandler) {
			return doSubscribe(pattern, listener);
		}

		private PubSubSubscription doSubscribe(String channel, PubSubMessageListener listener) {
			List<PubSubMessageListener> channelListeners = this.listeners.computeIfAbsent(channel,
					(key) -> new CopyOnWriteArrayList<>());
			channelListeners.add(listener);
			AtomicInteger count = this.subscriptionCounts.computeIfAbsent(channel, (key) -> new AtomicInteger());
			count.incrementAndGet();
			return new StubSubscription(channel, () -> {
				channelListeners.remove(listener);
				count.decrementAndGet();
			});
		}

	}

}

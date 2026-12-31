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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded delivery layer between the Lettuce pub/sub endpoint and user listeners. Every
 * subscription gets its own queue of at most {@link #DEFAULT_LISTENER_QUEUE_CAPACITY
 * DEFAULT_LISTENER_QUEUE_CAPACITY} messages; a slow listener can therefore never grow
 * memory without bound and never blocks the Netty IO thread. When a queue is full the
 * incoming message is dropped, a per-listener counter is incremented and the listener is
 * notified through {@link PubSubListener#onMessagesDropped(String, long)} — dropping is
 * explicit and observable, never silent.
 *
 * <p>
 * Delivery is serialized per listener (messages arrive in Redis order) while different
 * listeners are delivered independently.
 *
 * @author Easy Redis contributors
 */
public final class PubSubDispatcher implements AutoCloseable {

	/**
	 * Default per-listener queue capacity.
	 */
	public static final int DEFAULT_LISTENER_QUEUE_CAPACITY = 1024;

	private final int listenerQueueCapacity;

	private final List<Slot> channelSlots = new CopyOnWriteArrayList<>();

	private final List<Slot> patternSlots = new CopyOnWriteArrayList<>();

	private final ExecutorService executor;

	private final AtomicBoolean closed = new AtomicBoolean();

	/**
	 * Create a dispatcher with the default queue capacity.
	 */
	public PubSubDispatcher() {
		this(DEFAULT_LISTENER_QUEUE_CAPACITY);
	}

	/**
	 * Create a dispatcher.
	 * @param listenerQueueCapacity per-listener queue bound, must be positive
	 */
	public PubSubDispatcher(int listenerQueueCapacity) {
		if (listenerQueueCapacity < 1) {
			throw new IllegalArgumentException("listenerQueueCapacity must be >= 1");
		}
		this.listenerQueueCapacity = listenerQueueCapacity;
		// fixed two delivery threads: one stalled listener can occupy at most one
		// thread, so other listeners keep being delivered (bounded isolation)
		this.executor = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
				runnable -> {
					Thread thread = new Thread(runnable, "easy-redis-pubsub-dispatcher");
					thread.setDaemon(true);
					return thread;
				});
	}

	/**
	 * Listener for pub/sub messages. Implementations must not block for long; when they
	 * do, their own queue fills and excess messages are dropped with
	 * {@link #onMessagesDropped(String, long)} notifications.
	 */
	public interface PubSubListener {

		/**
		 * Handle one message, in Redis order.
		 * @param channel the channel the message arrived on (never the pattern)
		 * @param message the payload
		 */
		void onMessage(String channel, byte[] message);

		/**
		 * Notify that messages had to be dropped because this listener's bounded queue
		 * was full. Called at most once per dropped message, on the Netty IO thread —
		 * implementations must never block and never throw.
		 * @param channel the channel of the dropped message
		 * @param totalDropped cumulative number of dropped messages for this listener
		 */
		default void onMessagesDropped(String channel, long totalDropped) {
		}

		/**
		 * Notify that {@link #onMessage(String, byte[])} threw for one message. The
		 * failing message is skipped and delivery continues with the next one — a faulty
		 * listener can never wedge its own delivery loop. Called on a delivery thread;
		 * implementations must never throw.
		 * @param channel the channel of the message that failed
		 * @param failure the failure thrown by {@link #onMessage(String, byte[])}
		 */
		default void onDeliveryError(String channel, Throwable failure) {
		}

	}

	/**
	 * Handle for an active subscription; {@link #close() close} unregisters the listener
	 * from dispatching. Issuing {@code UNSUBSCRIBE} on the connection is the pub/sub API
	 * layer's job.
	 */
	public interface PubSubSubscription extends AutoCloseable {

		@Override
		void close();

	}

	/**
	 * Register a listener for an exact channel.
	 * @param channel the channel name
	 * @param listener the listener
	 * @return a handle to unregister
	 */
	public PubSubSubscription subscribeChannel(String channel, PubSubListener listener) {
		Slot slot = new Slot(channel, listener);
		this.channelSlots.add(slot);
		return () -> this.channelSlots.remove(slot);
	}

	/**
	 * Register a listener for a Redis glob-style pattern ({@code *}, {@code ?},
	 * {@code [...]}).
	 * @param pattern the channel pattern
	 * @param listener the listener
	 * @return a handle to unregister
	 */
	public PubSubSubscription subscribePattern(String pattern, PubSubListener listener) {
		Slot slot = new Slot(pattern, listener);
		this.patternSlots.add(slot);
		return () -> this.patternSlots.remove(slot);
	}

	/**
	 * Dispatch one incoming message. Called from the Lettuce listener on the IO thread;
	 * must stay cheap — it only enqueues.
	 * @param channel the channel the message arrived on
	 * @param message the payload
	 */
	public void dispatch(String channel, byte[] message) {
		if (this.closed.get()) {
			return;
		}
		for (Slot slot : this.channelSlots) {
			if (slot.selector.equals(channel)) {
				slot.offer(channel, message);
			}
		}
		for (Slot slot : this.patternSlots) {
			if (matchesGlob(slot.selector, channel)) {
				slot.offer(channel, message);
			}
		}
	}

	/**
	 * Stop dispatching and shut the delivery executor down with a bounded wait. In-flight
	 * deliveries are given a short grace period; after that close returns regardless —
	 * listeners run on daemon threads, so a wedged listener cannot block shutdown.
	 */
	@Override
	public void close() {
		if (this.closed.compareAndSet(false, true)) {
			this.channelSlots.clear();
			this.patternSlots.clear();
			this.executor.shutdown();
			try {
				this.executor.awaitTermination(5, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}
	}

	static boolean matchesGlob(String pattern, String value) {
		return globMatch(pattern, 0, value, 0);
	}

	private static boolean globMatch(String pattern, int p, String value, int v) {
		int patternLength = pattern.length();
		int valueLength = value.length();
		while (p < patternLength) {
			char pc = pattern.charAt(p);
			if (pc == '*') {
				for (int i = v; i <= valueLength; i++) {
					if (globMatch(pattern, p + 1, value, i)) {
						return true;
					}
				}
				return false;
			}
			if (v >= valueLength) {
				return false;
			}
			if (pc == '?') {
				p++;
				v++;
				continue;
			}
			if (pc == '[') {
				int end = pattern.indexOf(']', p);
				if (end < 0) {
					return value.charAt(v) == '[' && globMatch(pattern, p + 1, value, v + 1);
				}
				boolean negate = pattern.charAt(p + 1) == '^' || pattern.charAt(p + 1) == '!';
				boolean matched = false;
				char c = value.charAt(v);
				for (int i = p + (negate ? 2 : 1); i < end; i++) {
					if (i + 2 < end && pattern.charAt(i + 1) == '-') {
						if (c >= pattern.charAt(i) && c <= pattern.charAt(i + 2)) {
							matched = true;
						}
						i += 2;
					}
					else if (pattern.charAt(i) == c) {
						matched = true;
					}
				}
				if (matched == negate) {
					return false;
				}
				p = end + 1;
				v++;
				continue;
			}
			if (pc == '\\' && p + 1 < patternLength) {
				pc = pattern.charAt(++p);
			}
			if (value.charAt(v) != pc) {
				return false;
			}
			p++;
			v++;
		}
		return v == valueLength;
	}

	private final class Slot {

		private final String selector;

		private final PubSubListener listener;

		private final ArrayBlockingQueue<Delivery> queue;

		private final AtomicBoolean scheduled = new AtomicBoolean();

		private final AtomicLong dropped = new AtomicLong();

		Slot(String selector, PubSubListener listener) {
			this.selector = selector;
			this.listener = listener;
			this.queue = new ArrayBlockingQueue<>(PubSubDispatcher.this.listenerQueueCapacity);
		}

		void offer(String channel, byte[] message) {
			if (!this.queue.offer(new Delivery(channel, message))) {
				try {
					this.listener.onMessagesDropped(channel, this.dropped.incrementAndGet());
				}
				catch (Throwable ex) {
					// the drop callback runs on the Netty IO thread: a faulty listener
					// must never hurt the event loop
				}
				return;
			}
			if (this.scheduled.compareAndSet(false, true)) {
				PubSubDispatcher.this.executor.execute(this::drain);
			}
		}

		void drain() {
			try {
				Delivery delivery;
				while ((delivery = this.queue.poll()) != null) {
					try {
						this.listener.onMessage(delivery.channel, delivery.message);
					}
					catch (Throwable failure) {
						// isolate listener failures per message: skip the poisoned
						// message, keep delivering the rest
						try {
							this.listener.onDeliveryError(delivery.channel, failure);
						}
						catch (Throwable callbackFailure) {
							// the error callback must not throw either; nothing more to
							// do
						}
					}
				}
			}
			finally {
				this.scheduled.set(false);
				if (!this.queue.isEmpty() && this.scheduled.compareAndSet(false, true)) {
					PubSubDispatcher.this.executor.execute(this::drain);
				}
			}
		}

	}

	private static final class Delivery {

		private final String channel;

		private final byte[] message;

		Delivery(String channel, byte[] message) {
			this.channel = channel;
			this.message = message;
		}

	}

}

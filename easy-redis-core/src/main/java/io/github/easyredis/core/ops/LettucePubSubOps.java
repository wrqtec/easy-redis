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

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import io.lettuce.core.pubsub.RedisPubSubListener;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.retry.RetryMatrix;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Lettuce-backed {@link PubSubOps}/{@link AsyncPubSubOps} container. One dedicated
 * Pub/Sub connection carries every subscription; inbound messages hop from the Netty IO
 * thread to a bounded shared dispatch pool. Each subscription owns a serial queue
 * (bounded in messages and, instance-wide, in bytes), so per-channel order holds while
 * slow listeners only ever hurt themselves. All overflow, drop, delivery and resubscribe
 * events are counted for the metrics wiring (ER-130) and logged sampled.
 */
final class LettucePubSubOps implements PubSubOps, AutoCloseable {

	private static final Logger logger = LoggerFactory.getLogger(LettucePubSubOps.class);

	private static final int LOG_SAMPLE_RATE = 256;

	private final String instanceName;

	private final LettuceCommandExecutor executor;

	private final KeyCodec keyCodec;

	private final EasyRedisSerializer serializer;

	private final CapacitySettings capacity;

	private final EasyRedisConnectionFactory factory;

	private volatile StatefulRedisPubSubConnection<byte[], byte[]> connection;

	private final ExecutorService dispatcher;

	private final Map<ByteBuffer, LogicalSubscription> subscriptions = new ConcurrentHashMap<>();

	private final Set<ByteBuffer> everSubscribed = ConcurrentHashMap.newKeySet();

	private final AtomicLong queuedBytes = new AtomicLong();

	private final AtomicLong deliveredMessages = new AtomicLong();

	private final AtomicLong droppedNewest = new AtomicLong();

	private final AtomicLong droppedOldest = new AtomicLong();

	private final AtomicLong overflowCallbacks = new AtomicLong();

	private final AtomicLong listenerErrors = new AtomicLong();

	private final AtomicLong resubscribes = new AtomicLong();

	private final PubSubErrorHandler errorHandler;

	private final AtomicBoolean closed = new AtomicBoolean();

	LettucePubSubOps(EasyRedisConnectionFactory factory, LettuceCommandExecutor executor, KeyCodec keyCodec,
			EasyRedisSerializer serializer, CapacitySettings capacity, PubSubErrorHandler errorHandler) {
		this.instanceName = factory.getInstanceName();
		this.executor = executor;
		this.keyCodec = keyCodec;
		this.serializer = serializer;
		this.capacity = capacity;
		this.errorHandler = errorHandler;
		this.factory = factory;
		this.dispatcher = Executors.newFixedThreadPool(capacity.getPubSubThreads(), runnable -> {
			Thread thread = new Thread(runnable, "easyredis-" + this.instanceName + "-pubsub");
			thread.setDaemon(true);
			return thread;
		});
	}

	/**
	 * Return the shared pub/sub connection, opening it lazily on the first subscription.
	 * Instances that only publish (or are never used) never pay for a dedicated pub/sub
	 * connection.
	 * @return the shared pub/sub connection with the dispatch listener attached
	 */
	private StatefulRedisPubSubConnection<byte[], byte[]> connection() {
		StatefulRedisPubSubConnection<byte[], byte[]> current = this.connection;
		if (current == null) {
			synchronized (this) {
				current = this.connection;
				if (current == null) {
					current = this.factory.getPubSubConnection();
					current.addListener(new DispatchListener());
					this.connection = current;
				}
			}
		}
		return current;
	}

	/**
	 * Return the number of currently active subscriptions (channel and pattern).
	 * Read-only water level for the {@code easyredis.pubsub.subscriptions} gauge.
	 * @return active subscription count
	 */
	int getActiveSubscriptionCount() {
		return this.subscriptions.size();
	}

	@Override
	public long publish(String channel, Object value) {
		byte[] encodedChannel = this.keyCodec.encodeChannel(channel);
		byte[] payload = this.serializer.serialize(value);
		Long receivers = this.executor.execute("pubsub:publish", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedChannel.length + payload.length,
				conn -> OpsSupport.syncCommands(conn).publish(encodedChannel, payload));
		return (receivers != null) ? receivers : 0L;
	}

	/**
	 * The asynchronous publish view. Subscriptions stay on this {@link PubSubOps} because
	 * they are lifecycle-bound, not command-bound.
	 * @return the async publisher backed by this container
	 */
	AsyncPubSubOps async() {
		return new AsyncPubSubOps() {
			@Override
			public CompletableFuture<Long> publish(String channel, Object value) {
				byte[] encodedChannel = LettucePubSubOps.this.keyCodec.encodeChannel(channel);
				byte[] payload = LettucePubSubOps.this.serializer.serialize(value);
				return LettucePubSubOps.this.executor.executeAsync("pubsub:publish", false,
						encodedChannel.length + payload.length,
						conn -> OpsSupport.asyncCommands(conn).publish(encodedChannel, payload).toCompletableFuture());
			}
		};
	}

	@Override
	public PubSubSubscription subscribe(String channel, PubSubMessageListener listener) {
		return doSubscribe(channel, false, listener, PubSubOverflowPolicy.DROP_NEWEST, null);
	}

	@Override
	public PubSubSubscription subscribe(String channel, PubSubMessageListener listener,
			PubSubOverflowPolicy overflowPolicy) {
		return doSubscribe(channel, false, listener, overflowPolicy, null);
	}

	@Override
	public PubSubSubscription subscribe(String channel, PubSubMessageListener listener,
			PubSubOverflowHandler overflowHandler) {
		return doSubscribe(channel, false, listener, PubSubOverflowPolicy.CALLBACK, overflowHandler);
	}

	@Override
	public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener) {
		return doSubscribe(pattern, true, listener, PubSubOverflowPolicy.DROP_NEWEST, null);
	}

	@Override
	public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
			PubSubOverflowPolicy overflowPolicy) {
		return doSubscribe(pattern, true, listener, overflowPolicy, null);
	}

	@Override
	public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
			PubSubOverflowHandler overflowHandler) {
		return doSubscribe(pattern, true, listener, PubSubOverflowPolicy.CALLBACK, overflowHandler);
	}

	private PubSubSubscription doSubscribe(String channelOrPattern, boolean pattern, PubSubMessageListener listener,
			PubSubOverflowPolicy overflowPolicy, PubSubOverflowHandler overflowHandler) {
		if (this.closed.get()) {
			throw new IllegalStateException("PubSubOps for instance '" + this.instanceName + "' is closed");
		}
		if (channelOrPattern == null || channelOrPattern.isEmpty()) {
			throw new IllegalArgumentException("channel must not be empty");
		}
		if (listener == null) {
			throw new IllegalArgumentException("listener must not be null");
		}
		if (overflowPolicy == null) {
			throw new IllegalArgumentException("overflowPolicy must not be null");
		}
		if (overflowPolicy == PubSubOverflowPolicy.CALLBACK && overflowHandler == null) {
			throw new IllegalArgumentException("overflowHandler is required for the CALLBACK policy");
		}
		byte[] encoded = this.keyCodec.encodeChannel(channelOrPattern);
		ByteBuffer key = ByteBuffer.wrap(encoded);
		LogicalSubscription subscription = new LogicalSubscription(channelOrPattern, encoded, pattern, listener,
				overflowPolicy, overflowHandler);
		if (this.subscriptions.putIfAbsent(key, subscription) != null) {
			throw new IllegalStateException("instance '" + this.instanceName + "' already has a subscription on '"
					+ channelOrPattern + "'; close it first or share the listener");
		}
		try {
			if (pattern) {
				connection().sync().psubscribe(encoded);
			}
			else {
				connection().sync().subscribe(encoded);
			}
		}
		catch (RuntimeException ex) {
			this.subscriptions.remove(key, subscription);
			throw ex;
		}
		logger.debug("instance {} subscribed {} pattern={}", this.instanceName, channelOrPattern, pattern);
		return subscription;
	}

	/**
	 * Total messages delivered to listeners.
	 * @return delivered count
	 */
	long getDeliveredMessageCount() {
		return this.deliveredMessages.get();
	}

	/**
	 * Messages rejected under {@link PubSubOverflowPolicy#DROP_NEWEST DROP_NEWEST}.
	 * @return dropped count
	 */
	long getDroppedNewestCount() {
		return this.droppedNewest.get();
	}

	/**
	 * Messages evicted under {@link PubSubOverflowPolicy#DROP_OLDEST DROP_OLDEST}.
	 * @return evicted count
	 */
	long getDroppedOldestCount() {
		return this.droppedOldest.get();
	}

	/**
	 * Overflow handler invocations under {@link PubSubOverflowPolicy#CALLBACK CALLBACK}.
	 * @return callback count
	 */
	long getOverflowCallbackCount() {
		return this.overflowCallbacks.get();
	}

	/**
	 * Listener failures routed to the error handler.
	 * @return listener error count
	 */
	long getListenerErrorCount() {
		return this.listenerErrors.get();
	}

	/**
	 * Resubscribe events observed after reconnects. Redis Pub/Sub is at-most-once:
	 * messages published during the reconnect window are lost.
	 * @return resubscribe count
	 */
	long getResubscribeCount() {
		return this.resubscribes.get();
	}

	/**
	 * Currently buffered payload bytes across all subscriptions.
	 * @return buffered bytes
	 */
	long getQueuedBytes() {
		return this.queuedBytes.get();
	}

	/**
	 * Unsubscribe everything, drain queues and stop the dispatch pool. Idempotent; the
	 * dedicated Pub/Sub connection itself belongs to the connection factory.
	 */
	@Override
	public void close() {
		if (!this.closed.compareAndSet(false, true)) {
			return;
		}
		for (LogicalSubscription subscription : this.subscriptions.values()) {
			subscription.closeQuietly();
		}
		this.subscriptions.clear();
		this.dispatcher.shutdown();
		try {
			if (!this.dispatcher.awaitTermination(5, TimeUnit.SECONDS)) {
				this.dispatcher.shutdownNow();
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			this.dispatcher.shutdownNow();
		}
	}

	private void onMessage(byte[] subscribedAs, byte[] channel, byte[] payload, boolean patternMessage) {
		LogicalSubscription subscription = this.subscriptions.get(ByteBuffer.wrap(subscribedAs));
		if (subscription == null) {
			// unsubscribed but a late message arrived: drop silently
			return;
		}
		Delivery delivery = new Delivery(patternMessage ? channel : null, payload);
		synchronized (subscription) {
			if (!subscription.isActive()) {
				return;
			}
			boolean overflow = subscription.queue.size() >= this.capacity.getMaxPubSubMessagesPerListener()
					|| this.queuedBytes.get() + payload.length > this.capacity.getMaxPubSubQueuedBytes();
			if (overflow && !applyOverflow(subscription)) {
				return;
			}
			subscription.queue.addLast(delivery);
			subscription.queueBytes += payload.length;
			this.queuedBytes.addAndGet(payload.length);
			if (!subscription.scheduled) {
				subscription.scheduled = true;
				try {
					this.dispatcher.execute(() -> drain(subscription));
				}
				catch (RejectedExecutionException ex) {
					subscription.scheduled = false;
					releaseQueue(subscription);
					logger.warn("instance {} pubsub dispatcher rejected delivery on {}; queue dropped",
							this.instanceName, subscription.logicalName);
				}
			}
		}
	}

	/**
	 * Apply the overflow policy. Returns {@code true} when the incoming message may still
	 * be queued (DROP_OLDEST made room), {@code false} when it is dropped.
	 */
	private boolean applyOverflow(LogicalSubscription subscription) {
		String logical = subscription.logicalName;
		switch (subscription.overflowPolicy) {
			case DROP_OLDEST:
				Delivery oldest = subscription.queue.pollFirst();
				if (oldest != null) {
					subscription.queueBytes -= oldest.payload.length;
					this.queuedBytes.addAndGet(-oldest.payload.length);
				}
				long evicted = this.droppedOldest.incrementAndGet();
				if (evicted % LOG_SAMPLE_RATE == 1) {
					logger.warn("instance {} pubsub queue full on {}; evicted oldest (total {})", this.instanceName,
							logical, evicted);
				}
				return true;
			case CALLBACK:
				long callbacks = this.overflowCallbacks.incrementAndGet();
				if (callbacks % LOG_SAMPLE_RATE == 1) {
					logger.warn("instance {} pubsub queue full on {}; invoking overflow handler (total {})",
							this.instanceName, logical, callbacks);
				}
				// dispatch to keep user code off the IO thread
				try {
					this.dispatcher.execute(() -> {
						try {
							subscription.overflowHandler.onOverflow(this.instanceName, logical);
						}
						catch (RuntimeException ex) {
							reportError(logical, ex);
						}
					});
				}
				catch (RejectedExecutionException ex) {
					logger.warn("instance {} pubsub overflow handler rejected on {}", this.instanceName, logical);
				}
				return false;
			case DROP_NEWEST:
			default:
				long dropped = this.droppedNewest.incrementAndGet();
				if (dropped % LOG_SAMPLE_RATE == 1) {
					logger.warn(
							"instance {} pubsub queue full on {}; dropped newest message (total {}); "
									+ "Redis Pub/Sub cannot push the message back",
							this.instanceName, logical, dropped);
				}
				return false;
		}
	}

	private void drain(LogicalSubscription subscription) {
		try {
			while (true) {
				Delivery delivery;
				synchronized (subscription) {
					delivery = subscription.queue.pollFirst();
					if (delivery == null) {
						subscription.scheduled = false;
						if (subscription.queue.isEmpty()) {
							return;
						}
						// raced with a producer: stay scheduled and continue
						subscription.scheduled = true;
						continue;
					}
					subscription.queueBytes -= delivery.payload.length;
					this.queuedBytes.addAndGet(-delivery.payload.length);
				}
				deliver(subscription, delivery);
			}
		}
		finally {
			synchronized (subscription) {
				if (!subscription.queue.isEmpty() && !subscription.scheduled) {
					subscription.scheduled = true;
					try {
						this.dispatcher.execute(() -> drain(subscription));
					}
					catch (RejectedExecutionException ex) {
						subscription.scheduled = false;
						releaseQueue(subscription);
					}
				}
			}
		}
	}

	private void deliver(LogicalSubscription subscription, Delivery delivery) {
		String channel = (delivery.channel != null) ? this.keyCodec.decodeChannel(delivery.channel)
				: subscription.logicalName;
		String pattern = subscription.pattern ? subscription.logicalName : null;
		PubSubMessage message = new PubSubMessage(this.instanceName, channel, pattern, delivery.payload,
				(bytes, type) -> this.serializer.deserialize(bytes, type));
		try {
			subscription.listener.onMessage(message);
			this.deliveredMessages.incrementAndGet();
		}
		catch (RuntimeException ex) {
			reportError(subscription.logicalName, ex);
		}
	}

	private void reportError(String logicalChannel, RuntimeException error) {
		this.listenerErrors.incrementAndGet();
		try {
			this.errorHandler.onError(this.instanceName, logicalChannel, error);
		}
		catch (RuntimeException handlerFailure) {
			logger.warn("instance {} pubsub error handler failed on {}", this.instanceName, logicalChannel,
					handlerFailure);
		}
	}

	private void releaseQueue(LogicalSubscription subscription) {
		long bytes = subscription.queueBytes;
		subscription.queue.clear();
		subscription.queueBytes = 0;
		this.queuedBytes.addAndGet(-bytes);
	}

	private static final class Delivery {

		private final byte[] channel;

		private final byte[] payload;

		Delivery(byte[] channel, byte[] payload) {
			this.channel = channel;
			this.payload = payload;
		}

	}

	private final class LogicalSubscription implements PubSubSubscription {

		private final String logicalName;

		private final byte[] encoded;

		private final boolean pattern;

		private final PubSubMessageListener listener;

		private final PubSubOverflowPolicy overflowPolicy;

		private final PubSubOverflowHandler overflowHandler;

		private final ArrayDeque<Delivery> queue = new ArrayDeque<>();

		private final AtomicBoolean active = new AtomicBoolean(true);

		private long queueBytes;

		private boolean scheduled;

		LogicalSubscription(String logicalName, byte[] encoded, boolean pattern, PubSubMessageListener listener,
				PubSubOverflowPolicy overflowPolicy, PubSubOverflowHandler overflowHandler) {
			this.logicalName = logicalName;
			this.encoded = encoded;
			this.pattern = pattern;
			this.listener = listener;
			this.overflowPolicy = overflowPolicy;
			this.overflowHandler = overflowHandler;
		}

		@Override
		public String getChannel() {
			return this.logicalName;
		}

		@Override
		public boolean isActive() {
			return this.active.get();
		}

		@Override
		public void close() {
			if (!this.active.compareAndSet(true, false)) {
				return;
			}
			LettucePubSubOps.this.subscriptions.remove(ByteBuffer.wrap(this.encoded), this);
			synchronized (this) {
				releaseQueue(this);
			}
			if (this.pattern) {
				LettucePubSubOps.this.connection().sync().punsubscribe(this.encoded);
			}
			else {
				LettucePubSubOps.this.connection().sync().unsubscribe(this.encoded);
			}
		}

		void closeQuietly() {
			try {
				close();
			}
			catch (RuntimeException ex) {
				logger.warn("instance {} failed to unsubscribe {} during shutdown", LettucePubSubOps.this.instanceName,
						this.logicalName, ex);
			}
		}

	}

	private final class DispatchListener implements RedisPubSubListener<byte[], byte[]> {

		@Override
		public void message(byte[] channel, byte[] message) {
			onMessage(channel, channel, message, false);
		}

		@Override
		public void message(byte[] pattern, byte[] channel, byte[] message) {
			onMessage(pattern, channel, message, true);
		}

		@Override
		public void subscribed(byte[] channel, long count) {
			resubscribe(channel);
		}

		@Override
		public void psubscribed(byte[] pattern, long count) {
			resubscribe(pattern);
		}

		@Override
		public void unsubscribed(byte[] channel, long count) {
			LettucePubSubOps.this.everSubscribed.remove(ByteBuffer.wrap(channel));
		}

		@Override
		public void punsubscribed(byte[] pattern, long count) {
			LettucePubSubOps.this.everSubscribed.remove(ByteBuffer.wrap(pattern));
		}

		private void resubscribe(byte[] channel) {
			ByteBuffer key = ByteBuffer.wrap(channel);
			if (!LettucePubSubOps.this.everSubscribed.add(key)) {
				long total = LettucePubSubOps.this.resubscribes.incrementAndGet();
				logger.info(
						"instance {} resubscribed after a reconnect (total {}); "
								+ "messages published during the reconnect window were lost",
						LettucePubSubOps.this.instanceName, total);
			}
		}

	}

}

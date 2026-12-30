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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.core.ops.PubSubMessage;
import io.github.easyredis.core.ops.PubSubMessageListener;
import io.github.easyredis.core.ops.PubSubSubscription;

/**
 * Wait and wakeup service (design section 11.1): subscribe first, then try to acquire; a
 * wake notification releases exactly one waiter (FIFO, no thundering herd); a periodic
 * re-check bounds the damage of lost Pub/Sub messages to added latency.
 *
 * <p>
 * Resource bounds: all waiters of one manager share the instance's single Pub/Sub
 * subscription connection through {@code PubSubOps}; per lock name at most one
 * subscription is kept while waiters exist (refcounted), and the total number of waiting
 * threads is bounded by {@link LockSettings#getMaxWaiters() getMaxWaiters} — the budget
 * is exhausted fail-fast with {@code ER-LOCK-002}.
 *
 * @author Easy Redis contributors
 */
final class LockWaiterRegistry {

	/**
	 * Logical channel prefix for lock wake notifications; the instance channel prefix is
	 * applied by {@code PubSubOps} on subscribe and publish symmetrically.
	 */
	static final String CHANNEL_PREFIX = "easyredis:lock:notify:";

	/**
	 * Registration handle of one waiting thread.
	 */
	static final class Waiter implements PubSubMessageListener {

		private final String lockName;

		private final Semaphore wake = new Semaphore(0);

		private final AtomicBoolean active = new AtomicBoolean(true);

		Waiter(String lockName) {
			this.lockName = lockName;
		}

		String getLockName() {
			return this.lockName;
		}

		@Override
		public void onMessage(PubSubMessage message) {
			// notification payload is informational; the periodic re-check is the
			// authoritative fallback when messages are lost
			wake();
		}

		void wake() {
			this.wake.release();
		}

		/**
		 * Wait for a wake notification or the re-check timeout.
		 * @param timeoutMillis the maximum time to park
		 * @return {@code true} when woken by a notification
		 * @throws InterruptedException when interrupted while parked
		 */
		boolean await(long timeoutMillis) throws InterruptedException {
			return this.wake.tryAcquire(timeoutMillis, TimeUnit.MILLISECONDS);
		}

		/**
		 * Cancel this waiter; {@link #await await} keeps working so an in-progress wait
		 * can finish its deadline bookkeeping.
		 */
		void cancel() {
			this.active.set(false);
			this.wake.release();
		}

		boolean isActive() {
			return this.active.get();
		}

	}

	private final LockSettings settings;

	private final AtomicBoolean open = new AtomicBoolean(true);

	/**
	 * Guarded by itself: lock name to FIFO waiter queue.
	 */
	private final Map<String, Deque<Waiter>> waiters = new HashMap<>();

	/**
	 * Guarded by itself: lock name to live subscription.
	 */
	private final Map<String, PubSubSubscription> subscriptions = new HashMap<>();

	private int totalWaiters;

	LockWaiterRegistry(LockSettings settings) {
		this.settings = settings;
	}

	/**
	 * Admitted-channel factory; the manager injects its scope-admitted subscribe call.
	 */
	interface SubscriptionFactory {

		/**
		 * Subscribe to the wake channel of a lock.
		 * @param lockName the logical lock name
		 * @param dispatcher the dispatcher notified on wake messages
		 * @return the live subscription
		 */
		PubSubSubscription subscribe(String lockName, PubSubMessageListener dispatcher);

	}

	private SubscriptionFactory subscriptionFactory;

	void setSubscriptionFactory(SubscriptionFactory subscriptionFactory) {
		this.subscriptionFactory = subscriptionFactory;
	}

	/**
	 * Register a waiter and ensure the lock's wake subscription exists (subscribe first,
	 * before any acquire attempt).
	 * @param lockName the logical lock name
	 * @return the registered waiter
	 * @throws EasyRedisLockException {@code ER-LOCK-002} when the waiter budget is
	 * exhausted, or {@code ER-LOCK-007} when the registry is closed
	 */
	Waiter register(String lockName) {
		Waiter waiter = new Waiter(lockName);
		synchronized (this.waiters) {
			if (!this.open.get()) {
				throw new EasyRedisLockException(LockErrorCode.LOCK_MANAGER_CLOSED,
						"lock manager is closed; waiter for '" + lockName + "' was rejected");
			}
			if (this.totalWaiters >= this.settings.getMaxWaiters()) {
				throw new EasyRedisLockException(LockErrorCode.WAITER_BUDGET_EXHAUSTED, "waiter budget exhausted ("
						+ this.settings.getMaxWaiters() + "); rejecting waiter for '" + lockName + "'");
			}
			this.waiters.computeIfAbsent(lockName, (name) -> new ArrayDeque<>()).addLast(waiter);
			this.totalWaiters++;
			if (!this.subscriptions.containsKey(lockName)) {
				try {
					this.subscriptions.put(lockName, this.subscriptionFactory.subscribe(lockName, this::dispatch));
				}
				catch (RuntimeException | Error ex) {
					Deque<Waiter> queue = this.waiters.get(lockName);
					queue.removeLast();
					this.totalWaiters--;
					if (queue.isEmpty()) {
						this.waiters.remove(lockName);
					}
					waiter.cancel();
					throw ex;
				}
			}
		}
		return waiter;
	}

	private void dispatch(PubSubMessage message) {
		Waiter lucky = null;
		String lockName = lockNameFromChannel(message.getChannel());
		synchronized (this.waiters) {
			Deque<Waiter> queue = (lockName != null) ? this.waiters.get(lockName) : null;
			if (queue != null) {
				while (!queue.isEmpty() && lucky == null) {
					Waiter candidate = queue.peekFirst();
					if (candidate.isActive()) {
						lucky = candidate;
					}
					else {
						queue.pollFirst();
					}
				}
			}
		}
		if (lucky != null) {
			lucky.wake();
		}
	}

	/**
	 * Requeue a waiter at the tail after a failed retry so the next notification wakes a
	 * different waiter (cascading single-wake).
	 * @param waiter the waiter
	 */
	void requeue(Waiter waiter) {
		synchronized (this.waiters) {
			Deque<Waiter> queue = this.waiters.get(waiter.getLockName());
			if (queue != null && waiter.isActive()) {
				queue.remove(waiter);
				queue.addLast(waiter);
			}
		}
	}

	/**
	 * Deregister a waiter; closes the lock's wake subscription when the last waiter
	 * leaves, so subscriptions never leak.
	 * @param waiter the waiter
	 */
	void deregister(Waiter waiter) {
		PubSubSubscription toClose = null;
		synchronized (this.waiters) {
			Deque<Waiter> queue = this.waiters.get(waiter.getLockName());
			if (queue != null) {
				if (queue.remove(waiter)) {
					this.totalWaiters--;
				}
				if (queue.isEmpty()) {
					this.waiters.remove(waiter.getLockName());
					toClose = this.subscriptions.remove(waiter.getLockName());
				}
			}
		}
		waiter.cancel();
		if (toClose != null) {
			toClose.close();
		}
	}

	/**
	 * Wake the longest-waiting waiter of a lock; called by the manager after it publishes
	 * a release notification so local waiters proceed even when the publish round trip is
	 * delayed.
	 * @param lockName the logical lock name
	 */
	void wakeOne(String lockName) {
		Waiter lucky;
		synchronized (this.waiters) {
			Deque<Waiter> queue = this.waiters.get(lockName);
			lucky = (queue != null) ? queue.peekFirst() : null;
		}
		if (lucky != null) {
			lucky.wake();
		}
	}

	/**
	 * Close the registry: cancel every waiter and close every subscription.
	 * @return the cancelled waiters for the manager to fail fast
	 */
	List<Waiter> close() {
		List<Waiter> cancelled = new ArrayList<>();
		List<PubSubSubscription> toClose = new ArrayList<>();
		synchronized (this.waiters) {
			this.open.set(false);
			for (Deque<Waiter> queue : this.waiters.values()) {
				cancelled.addAll(queue);
			}
			this.waiters.clear();
			this.totalWaiters = 0;
			toClose.addAll(this.subscriptions.values());
			this.subscriptions.clear();
		}
		for (Waiter waiter : cancelled) {
			waiter.cancel();
		}
		for (PubSubSubscription subscription : toClose) {
			subscription.close();
		}
		return cancelled;
	}

	/**
	 * Return the number of currently waiting threads.
	 * @return the waiter count
	 */
	int waiterCount() {
		synchronized (this.waiters) {
			return this.totalWaiters;
		}
	}

	/**
	 * Return the number of live wake subscriptions.
	 * @return the subscription count
	 */
	int subscriptionCount() {
		synchronized (this.waiters) {
			return this.subscriptions.size();
		}
	}

	/**
	 * Map a wake channel back to its lock name.
	 * @param channel the logical channel (instance channel prefix already stripped)
	 * @return the lock name, or {@code null} when the channel is not a lock channel
	 */
	static String lockNameFromChannel(String channel) {
		if (channel != null && channel.startsWith(CHANNEL_PREFIX)) {
			return channel.substring(CHANNEL_PREFIX.length());
		}
		return null;
	}

	/**
	 * Build the wake channel of a lock.
	 * @param lockName the logical lock name
	 * @return the logical channel
	 */
	static String channelFor(String lockName) {
		return CHANNEL_PREFIX + lockName;
	}

}

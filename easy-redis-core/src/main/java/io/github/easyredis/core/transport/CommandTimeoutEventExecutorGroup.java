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
package io.github.easyredis.core.transport;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Delayed;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import io.netty.util.concurrent.DefaultEventExecutorGroup;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.DefaultThreadFactory;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.ScheduledFuture;

/**
 * Event executors whose long-lived one-shot command-expiry tasks use deadline buckets
 * instead of an ordered scheduler queue. Cancellation removes a command from its bucket
 * on the completing thread, rather than sending every cancelled command through a single
 * timer-thread queue. Expired commands are dispatched back to their selected event
 * executor; the single timer thread never runs command callbacks. Short timeouts and
 * other scheduled-task shapes retain Netty's standard semantics.
 *
 * @author Easy Redis contributors
 */
final class CommandTimeoutEventExecutorGroup extends DefaultEventExecutorGroup {

	private static final long TIMER_TICK_NANOS = TimeUnit.MILLISECONDS.toNanos(100);

	private static final long WHEEL_THRESHOLD_NANOS = TimeUnit.SECONDS.toNanos(1);

	private static final int TIMER_WHEEL_SIZE = 512;

	private static final int TIMER_WHEEL_MASK = TIMER_WHEEL_SIZE - 1;

	private final long originNanos = System.nanoTime();

	private final DeadlineBucket[] buckets = new DeadlineBucket[TIMER_WHEEL_SIZE];

	private final AtomicLong lastTick = new AtomicLong();

	private final AtomicBoolean timerStopped = new AtomicBoolean();

	private final ReentrantReadWriteLock lifecycle = new ReentrantReadWriteLock();

	private final ScheduledThreadPoolExecutor timer;

	CommandTimeoutEventExecutorGroup(int threads) {
		super(threads, new DefaultThreadFactory("easy-redis-computation", true));
		for (int index = 0; index < this.buckets.length; index++) {
			this.buckets[index] = new DeadlineBucket();
		}
		this.timer = new ScheduledThreadPoolExecutor(1, new DefaultThreadFactory("easy-redis-command-timeout", true));
		this.timer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
		this.timer.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
		this.timer.scheduleAtFixedRate(this::expireReadyBuckets, TIMER_TICK_NANOS, TIMER_TICK_NANOS,
				TimeUnit.NANOSECONDS);
	}

	@Override
	public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
		Objects.requireNonNull(command, "command");
		Objects.requireNonNull(unit, "unit");
		this.lifecycle.readLock().lock();
		try {
			if (isShuttingDown() || this.timerStopped.get()) {
				throw new RejectedExecutionException("Command timeout scheduler is shutting down");
			}
			long delayNanos = unit.toNanos(delay);
			if (delayNanos < WHEEL_THRESHOLD_NANOS) {
				return super.schedule(command, delay, unit);
			}
			long deadline = System.nanoTime() + delayNanos;
			long deadlineTick = tickAt(deadline) + 1;
			WheelScheduledFuture future = new WheelScheduledFuture(next(), command, deadline, deadlineTick);
			DeadlineBucket bucket = this.buckets[(int) (deadlineTick & TIMER_WHEEL_MASK)];
			boolean expired = false;
			synchronized (bucket) {
				// The worker publishes a tick before locking its bucket. Recheck under
				// the same lock so a late registration cannot wait for a full wheel turn.
				if (deadlineTick <= this.lastTick.get()) {
					expired = true;
				}
				else {
					future.bucket = bucket;
					bucket.tasks.add(future);
				}
			}
			if (expired) {
				this.timer.execute(future::expire);
			}
			return future;
		}
		finally {
			this.lifecycle.readLock().unlock();
		}
	}

	@Override
	public Future<?> shutdownGracefully(long quietPeriod, long timeout, TimeUnit unit) {
		List<WheelScheduledFuture> pending = new ArrayList<>();
		this.lifecycle.writeLock().lock();
		try {
			if (this.timerStopped.compareAndSet(false, true)) {
				this.timer.shutdownNow();
				for (DeadlineBucket bucket : this.buckets) {
					synchronized (bucket) {
						for (WheelScheduledFuture future : bucket.tasks) {
							future.bucket = null;
							pending.add(future);
						}
						bucket.tasks.clear();
					}
				}
			}
		}
		finally {
			this.lifecycle.writeLock().unlock();
		}
		for (WheelScheduledFuture future : pending) {
			future.cancel(false);
		}
		return super.shutdownGracefully(quietPeriod, timeout, unit);
	}

	private void expireReadyBuckets() {
		long currentTick = tickAt(System.nanoTime());
		while (this.lastTick.get() < currentTick) {
			long nextTick = this.lastTick.get() + 1;
			// Publish before locking the bucket; schedule rechecks this value under
			// the bucket lock to close the registration/expiration race.
			this.lastTick.set(nextTick);
			expireBucket(nextTick);
		}
	}

	private void expireBucket(long tick) {
		DeadlineBucket bucket = this.buckets[(int) (tick & TIMER_WHEEL_MASK)];
		List<WheelScheduledFuture> expired = null;
		synchronized (bucket) {
			Iterator<WheelScheduledFuture> iterator = bucket.tasks.iterator();
			while (iterator.hasNext()) {
				WheelScheduledFuture future = iterator.next();
				if (future.deadlineTick > tick) {
					continue;
				}
				iterator.remove();
				future.bucket = null;
				if (future.beginExpiration()) {
					if (expired == null) {
						expired = new ArrayList<>();
					}
					expired.add(future);
				}
			}
		}
		if (expired != null) {
			for (WheelScheduledFuture future : expired) {
				future.dispatch();
			}
		}
	}

	private long tickAt(long nanoTime) {
		return (nanoTime - this.originNanos) / TIMER_TICK_NANOS;
	}

	private static final class DeadlineBucket {

		private final Set<WheelScheduledFuture> tasks = new HashSet<>();

	}

	private static final class WheelScheduledFuture extends DefaultPromise<Void>
			implements ScheduledFuture<Void>, Runnable {

		private final Runnable command;

		private final long deadline;

		private final long deadlineTick;

		private DeadlineBucket bucket;

		private WheelScheduledFuture(EventExecutor executor, Runnable command, long deadline, long deadlineTick) {
			super(executor);
			this.command = command;
			this.deadline = deadline;
			this.deadlineTick = deadlineTick;
		}

		private void expire() {
			if (beginExpiration()) {
				dispatch();
			}
		}

		private void dispatch() {
			try {
				executor().execute(this);
			}
			catch (Throwable ex) {
				tryFailure(ex);
			}
		}

		private boolean beginExpiration() {
			return setUncancellable();
		}

		@Override
		public void run() {
			try {
				this.command.run();
				trySuccess(null);
			}
			catch (Throwable ex) {
				tryFailure(ex);
			}
		}

		@Override
		public boolean cancel(boolean mayInterruptIfRunning) {
			if (!super.cancel(mayInterruptIfRunning)) {
				return false;
			}
			DeadlineBucket current = this.bucket;
			if (current != null) {
				synchronized (current) {
					current.tasks.remove(this);
				}
				this.bucket = null;
			}
			return true;
		}

		@Override
		public long getDelay(TimeUnit unit) {
			return unit.convert(this.deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
		}

		@Override
		public int compareTo(Delayed other) {
			if (other == this) {
				return 0;
			}
			return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS));
		}

	}

}

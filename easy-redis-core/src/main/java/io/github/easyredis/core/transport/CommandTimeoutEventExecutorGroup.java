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

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Delayed;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.netty.util.HashedWheelTimer;
import io.netty.util.Timeout;
import io.netty.util.TimerTask;
import io.netty.util.concurrent.DefaultEventExecutorGroup;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.DefaultThreadFactory;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.ScheduledFuture;

/**
 * Event executors whose long-lived one-shot command-expiry tasks use a timing wheel
 * instead of allocating and cancelling an entry in an ordered scheduler queue for every
 * Redis command. Short timeouts and other scheduled-task shapes retain Netty's standard
 * semantics.
 *
 * @author Easy Redis contributors
 */
final class CommandTimeoutEventExecutorGroup extends DefaultEventExecutorGroup {

	private static final long TIMER_TICK_MILLIS = 100;

	private static final long WHEEL_THRESHOLD_NANOS = TimeUnit.SECONDS.toNanos(1);

	private static final int TIMER_WHEEL_SIZE = 512;

	private final HashedWheelTimer timer;

	private final AtomicBoolean timerStopped = new AtomicBoolean();

	CommandTimeoutEventExecutorGroup(int threads) {
		super(threads, new DefaultThreadFactory("easy-redis-computation", true));
		this.timer = new HashedWheelTimer(new DefaultThreadFactory("easy-redis-command-timeout", true),
				TIMER_TICK_MILLIS, TimeUnit.MILLISECONDS, TIMER_WHEEL_SIZE);
	}

	@Override
	public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
		Objects.requireNonNull(command, "command");
		Objects.requireNonNull(unit, "unit");
		if (isShuttingDown() || this.timerStopped.get()) {
			throw new RejectedExecutionException("Command timeout scheduler is shutting down");
		}
		long delayNanos = unit.toNanos(delay);
		if (delayNanos < WHEEL_THRESHOLD_NANOS) {
			return super.schedule(command, delay, unit);
		}
		WheelScheduledFuture future = new WheelScheduledFuture(next(), command, delayNanos);
		try {
			future.timeout = this.timer.newTimeout(future, delay, unit);
			return future;
		}
		catch (IllegalStateException ex) {
			throw new RejectedExecutionException("Command timeout scheduler is stopped", ex);
		}
	}

	@Override
	public Future<?> shutdownGracefully(long quietPeriod, long timeout, TimeUnit unit) {
		if (this.timerStopped.compareAndSet(false, true)) {
			Set<Timeout> unprocessed = this.timer.stop();
			for (Timeout pending : unprocessed) {
				TimerTask task = pending.task();
				if (task instanceof WheelScheduledFuture) {
					((WheelScheduledFuture) task).cancel(false);
				}
			}
		}
		return super.shutdownGracefully(quietPeriod, timeout, unit);
	}

	private static final class WheelScheduledFuture extends DefaultPromise<Void>
			implements ScheduledFuture<Void>, TimerTask {

		private final Runnable command;

		private final long deadline;

		private volatile Timeout timeout;

		private WheelScheduledFuture(EventExecutor executor, Runnable command, long delayNanos) {
			super(executor);
			this.command = command;
			this.deadline = System.nanoTime() + delayNanos;
		}

		@Override
		public void run(Timeout expired) {
			if (!setUncancellable()) {
				return;
			}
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
			Timeout current = this.timeout;
			if (current != null) {
				current.cancel();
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

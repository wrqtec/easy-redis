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
package io.github.easyredis.core.backpressure;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.exception.BackpressureTimeoutException;
import io.github.easyredis.core.exception.QueueFullException;

/**
 * Bounded admission control in front of a connection's in-flight window. Every command
 * acquires a {@link Permit} before dispatch and releases it when the result (or failure)
 * arrives. Three independent bounds, all from {@link CapacitySettings} with no
 * "unlimited" escape hatch:
 *
 * <ul>
 * <li>in-flight permits — how many commands may be outstanding at once</li>
 * <li>waiting callers — how many threads may block waiting for a permit before the queue
 * is declared full</li>
 * <li>queued bytes — an estimate of payload bytes admitted but not yet answered</li>
 * </ul>
 *
 * <p>
 * Queue wait time is bounded by the caller-supplied maximum and is deliberately separate
 * from the Redis command timeout: a caller can distinguish "never got a permit"
 * ({@link BackpressureTimeoutException}) from "dispatched but no answer" (command
 * timeout). Nothing is ever queued silently in the background.
 *
 * @author Easy Redis contributors
 */
public final class BackpressureGuard {

	private final Semaphore inFlight;

	private final int maxInFlight;

	private final int maxWaitingCallers;

	private final long maxQueuedBytes;

	private final AtomicInteger waitingCallers = new AtomicInteger();

	private final AtomicLong queuedBytes = new AtomicLong();

	private final String instanceName;

	/**
	 * Create a guard for one instance.
	 * @param settings the capacity settings
	 * @param instanceName the owning instance, used in exception messages
	 */
	public BackpressureGuard(CapacitySettings settings, String instanceName) {
		this(settings.getMaxInFlight(), settings.getMaxWaitingCallers(), settings.getMaxQueuedBytes(), instanceName);
	}

	BackpressureGuard(int maxInFlight, int maxWaitingCallers, long maxQueuedBytes, String instanceName) {
		this.inFlight = new Semaphore(maxInFlight, true);
		this.maxInFlight = maxInFlight;
		this.maxWaitingCallers = maxWaitingCallers;
		this.maxQueuedBytes = maxQueuedBytes;
		this.instanceName = instanceName;
	}

	/**
	 * Acquire a permit without estimating bytes (for commands whose payload is tiny, e.g.
	 * PING).
	 * @param maxWait how long the caller may wait for a permit; must be positive and is
	 * independent of the command timeout
	 * @return the permit; must be closed exactly once
	 * @throws QueueFullException when the waiting-caller or byte bound is already
	 * exhausted
	 * @throws BackpressureTimeoutException when no permit became available within
	 * {@code maxWait}
	 */
	public Permit acquire(Duration maxWait) {
		return acquire(maxWait, 0L);
	}

	/**
	 * Acquire a permit accounting an estimated payload size.
	 * @param maxWait how long the caller may wait for a permit
	 * @param estimatedBytes estimated payload bytes admitted; non-negative
	 * @return the permit; must be closed exactly once
	 */
	public Permit acquire(Duration maxWait, long estimatedBytes) {
		if (estimatedBytes < 0) {
			throw new IllegalArgumentException("estimatedBytes must be >= 0");
		}
		if (maxWait == null || maxWait.isNegative() || maxWait.isZero()) {
			throw new IllegalArgumentException("maxWait must be positive");
		}
		if (!reserveBytes(estimatedBytes)) {
			throw new QueueFullException(this.instanceName,
					"queued-bytes bound exhausted (" + this.maxQueuedBytes + " bytes); fail fast instead of queueing");
		}
		try {
			// The fair zero-time acquire respects queued waiters. Only callers which
			// actually have to wait consume the bounded waiting-caller budget.
			if (!this.inFlight.tryAcquire(0, TimeUnit.MILLISECONDS)) {
				int waiting = this.waitingCallers.incrementAndGet();
				try {
					if (waiting > this.maxWaitingCallers) {
						throw new QueueFullException(this.instanceName, "waiting-callers bound exhausted ("
								+ this.maxWaitingCallers + "); fail fast instead of queueing");
					}
					if (!this.inFlight.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS)) {
						throw new BackpressureTimeoutException(this.instanceName,
								"no in-flight permit within " + maxWait.toMillis() + " ms");
					}
				}
				finally {
					this.waitingCallers.decrementAndGet();
				}
			}
		}
		catch (RuntimeException ex) {
			this.queuedBytes.addAndGet(-estimatedBytes);
			throw ex;
		}
		catch (InterruptedException ex) {
			this.queuedBytes.addAndGet(-estimatedBytes);
			Thread.currentThread().interrupt();
			throw new BackpressureTimeoutException(this.instanceName,
					"interrupted while waiting for an in-flight permit", ex);
		}
		return new Permit(estimatedBytes);
	}

	private boolean reserveBytes(long estimatedBytes) {
		if (estimatedBytes == 0) {
			return true;
		}
		for (;;) {
			long current = this.queuedBytes.get();
			if (current + estimatedBytes > this.maxQueuedBytes) {
				return false;
			}
			if (this.queuedBytes.compareAndSet(current, current + estimatedBytes)) {
				return true;
			}
		}
	}

	/**
	 * Return the number of permits still available.
	 * @return available in-flight permits
	 */
	public int getAvailablePermits() {
		return this.inFlight.availablePermits();
	}

	/**
	 * Return the configured total number of in-flight permits.
	 * @return total in-flight permits
	 */
	public int getMaxInFlight() {
		return this.maxInFlight;
	}

	/**
	 * Return the number of callers currently waiting for a permit.
	 * @return waiting callers
	 */
	public int getWaitingCallers() {
		return this.waitingCallers.get();
	}

	/**
	 * Return the currently admitted queued-byte estimate.
	 * @return queued bytes
	 */
	public long getQueuedBytes() {
		return this.queuedBytes.get();
	}

	/**
	 * An admitted slot. {@link #close() close} returns the in-flight permit and the byte
	 * reservation exactly once; further closes are ignored so async error paths cannot
	 * corrupt the accounting.
	 */
	public final class Permit implements AutoCloseable {

		private final long bytes;

		private boolean released;

		private Permit(long bytes) {
			this.bytes = bytes;
		}

		@Override
		public synchronized void close() {
			if (this.released) {
				return;
			}
			this.released = true;
			if (this.bytes > 0) {
				BackpressureGuard.this.queuedBytes.addAndGet(-this.bytes);
			}
			BackpressureGuard.this.inFlight.release();
		}

	}

}

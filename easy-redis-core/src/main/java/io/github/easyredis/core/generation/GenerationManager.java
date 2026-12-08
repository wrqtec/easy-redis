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
package io.github.easyredis.core.generation;

import java.time.Duration;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.core.ops.EasyRedisClient;

/**
 * Owns client generations and their counted leases. New traffic always uses the current
 * generation; old clients close at lease drain or their bounded retention deadline.
 */
public final class GenerationManager implements AutoCloseable {

	private final Set<Generation> retiring = new HashSet<>();

	private final ScheduledExecutorService scheduler;

	private final long maxRetentionNanos;

	private final GenerationReadiness readiness;

	private Generation current;

	private long sequence;

	private boolean closed;

	public GenerationManager(EasyRedisClient initial, Duration maxRetention) {
		this(initial, maxRetention, GenerationReadiness.requireUp());
	}

	public GenerationManager(EasyRedisClient initial, Duration maxRetention, GenerationReadiness readiness) {
		Objects.requireNonNull(initial, "initial client must not be null");
		if (maxRetention == null || maxRetention.isZero() || maxRetention.isNegative()) {
			throw new GenerationUsageException("maxRetention must be positive");
		}
		this.maxRetentionNanos = maxRetention.toNanos();
		this.readiness = Objects.requireNonNull(readiness, "readiness must not be null");
		this.current = new Generation(0, initial);
		this.scheduler = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
			@Override
			public Thread newThread(Runnable runnable) {
				Thread thread = new Thread(runnable, "easyredis-generation-retirement");
				thread.setDaemon(true);
				return thread;
			}
		});
	}

	/** Acquire the current generation. New work fails after manager close. */
	public synchronized GenerationLease acquire() {
		if (this.closed) {
			throw new EasyRedisGenerationException(GenerationErrorCode.CLOSED, "generation manager is closed");
		}
		Generation leased = this.current;
		leased.references++;
		return new GenerationLease(leased.id, leased.client, () -> release(leased));
	}

	/** Validate and publish a caller-created client as the new generation. */
	public long publish(EasyRedisClient next) {
		Objects.requireNonNull(next, "next client must not be null");
		try {
			this.readiness.validate(next);
		}
		catch (RuntimeException ex) {
			try {
				next.close();
			}
			catch (RuntimeException ignored) {
				// Validation failure still has to release the rejected client.
			}
			if (ex instanceof GenerationNotReadyException) {
				throw ex;
			}
			throw new GenerationNotReadyException("new Redis generation readiness validation failed", ex);
		}
		Generation previous;
		Generation replacement;
		synchronized (this) {
			if (this.closed) {
				next.close();
				throw new EasyRedisGenerationException(GenerationErrorCode.CLOSED, "generation manager is closed");
			}
			if (next == this.current.client) {
				throw new GenerationUsageException("published client must be a new generation instance");
			}
			previous = this.current;
			replacement = new Generation(previous.id + 1, next);
			this.current = replacement;
			previous.retiring = true;
			previous.retireAt = System.nanoTime() + this.maxRetentionNanos;
			this.retiring.add(previous);
			this.sequence = replacement.id;
			if (previous.references == 0) {
				closeGeneration(previous);
			}
			else {
				this.scheduler.schedule(() -> expire(previous), this.maxRetentionNanos, TimeUnit.NANOSECONDS);
			}
		}
		return replacement.id;
	}

	/** Current generation id, stable and monotonically increasing. */
	public synchronized long currentGeneration() {
		return this.current.id;
	}

	/**
	 * Current client for the routing facade; callers must hold a lease while using it.
	 */
	synchronized EasyRedisClient currentClient() {
		return this.current.client;
	}

	public synchronized int retiringGenerations() {
		return this.retiring.size();
	}

	public synchronized long activeReferences() {
		long count = this.current.references;
		for (Generation generation : this.retiring) {
			count += generation.references;
		}
		return count;
	}

	/** Stop new work and wait for all leases up to the supplied budget. */
	public boolean drain(Duration timeout) {
		if (timeout == null || timeout.isNegative()) {
			throw new GenerationUsageException("drain timeout must not be negative");
		}
		long deadline = System.nanoTime() + timeout.toNanos();
		synchronized (this) {
			this.closed = true;
			while (activeReferences() > 0) {
				long remaining = deadline - System.nanoTime();
				if (remaining <= 0) {
					break;
				}
				try {
					TimeUnit.NANOSECONDS.timedWait(this, remaining);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					break;
				}
			}
			Set<Generation> all = new HashSet<>(this.retiring);
			all.add(this.current);
			for (Generation generation : all) {
				closeGeneration(generation);
			}
			this.retiring.clear();
		}
		this.scheduler.shutdownNow();
		return activeReferences() == 0;
	}

	@Override
	public void close() {
		drain(Duration.ofNanos(this.maxRetentionNanos));
	}

	private void release(Generation generation) {
		synchronized (this) {
			if (generation.references > 0) {
				generation.references--;
			}
			if (generation.retiring && generation.references == 0) {
				closeGeneration(generation);
			}
			this.notifyAll();
		}
	}

	private void expire(Generation generation) {
		synchronized (this) {
			if (this.retiring.contains(generation)) {
				generation.expired = true;
				closeGeneration(generation);
			}
			this.notifyAll();
		}
	}

	private void closeGeneration(Generation generation) {
		if (generation.closed) {
			return;
		}
		generation.closed = true;
		this.retiring.remove(generation);
		generation.client.close();
	}

	private static final class Generation {

		private final long id;

		private final EasyRedisClient client;

		private long references;

		private boolean retiring;

		private boolean expired;

		private boolean closed;

		private long retireAt;

		private Generation(long id, EasyRedisClient client) {
			this.id = id;
			this.client = client;
		}

	}

}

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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.ops.EasyRedisClient;

/**
 * Owns client generations and their counted leases. New traffic always uses the current
 * generation; old clients close at lease drain or their bounded retention deadline.
 */
public final class GenerationManager implements AutoCloseable {

	private final Set<Generation> retiring = new HashSet<>();

	private final Map<Long, List<Runnable>> generationActions = new HashMap<>();

	private final ScheduledExecutorService scheduler;

	private final long maxRetentionNanos;

	private final GenerationReadiness readiness;

	private final EasyRedisMetrics metrics;

	private final String instanceName;

	private Generation current;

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
		this.metrics = initial.metrics();
		this.instanceName = initial.getInstanceName();
		this.current = new Generation(0, initial);
		this.scheduler = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
			@Override
			public Thread newThread(Runnable runnable) {
				Thread thread = new Thread(runnable, "easyredis-generation-retirement");
				thread.setDaemon(true);
				return thread;
			}
		});
		this.metrics.bindGenerationGauges(this.instanceName, this::retiringGenerations, this::activeReferences);
	}

	/** Acquire the current generation. New work fails after manager close. */
	public synchronized GenerationLease acquire() {
		if (this.closed) {
			throw new EasyRedisGenerationException(GenerationErrorCode.CLOSED, "generation manager is closed");
		}
		Generation leased = this.current;
		GenerationLease lease = new GenerationLease(leased.id, leased.client, (resource) -> release(leased, resource));
		leased.leases.add(lease);
		leased.references++;
		return lease;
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
		Generation close = null;
		List<Runnable> actions = new ArrayList<>();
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
			this.retiring.add(previous);
			if (previous.references == 0) {
				close = previous;
			}
			else {
				this.scheduler.schedule(() -> expire(previous), this.maxRetentionNanos, TimeUnit.NANOSECONDS);
			}
			Iterator<Map.Entry<Long, List<Runnable>>> pending = this.generationActions.entrySet().iterator();
			while (pending.hasNext()) {
				Map.Entry<Long, List<Runnable>> entry = pending.next();
				if (entry.getKey() < replacement.id) {
					actions.addAll(entry.getValue());
					pending.remove();
				}
			}
		}
		for (Runnable action : actions) {
			action.run();
		}
		if (close != null) {
			closeGeneration(close);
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

	void afterGeneration(long generation, Runnable action) {
		boolean runNow;
		synchronized (this) {
			if (this.closed) {
				return;
			}
			runNow = this.current.id > generation;
			if (!runNow) {
				this.generationActions.computeIfAbsent(generation, key -> new ArrayList<>()).add(action);
			}
		}
		if (runNow) {
			action.run();
		}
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
		Set<Generation> all = new HashSet<>();
		synchronized (this) {
			this.closed = true;
			this.generationActions.clear();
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
			all.addAll(this.retiring);
			all.add(this.current);
			this.retiring.clear();
		}
		for (Generation generation : all) {
			closeGeneration(generation);
		}
		this.scheduler.shutdownNow();
		synchronized (this) {
			return activeReferences() == 0;
		}
	}

	@Override
	public void close() {
		drain(Duration.ofNanos(this.maxRetentionNanos));
	}

	private void release(Generation generation, GenerationLease lease) {
		Generation close = null;
		synchronized (this) {
			generation.leases.remove(lease);
			if (generation.references > 0) {
				generation.references--;
			}
			if (generation.retiring && generation.references == 0) {
				close = generation;
			}
			this.notifyAll();
		}
		if (close != null) {
			closeGeneration(close);
		}
	}

	private void expire(Generation generation) {
		Generation close = null;
		synchronized (this) {
			if (this.retiring.contains(generation)) {
				generation.expired = true;
				close = generation;
			}
			this.notifyAll();
		}
		if (close != null) {
			closeGeneration(close);
		}
	}

	private void closeGeneration(Generation generation) {
		Set<GenerationLease> leases;
		String outcome;
		boolean managerClosed;
		synchronized (this) {
			if (generation.closed) {
				return;
			}
			generation.closed = true;
			leases = new HashSet<>(generation.leases);
			managerClosed = this.closed;
			outcome = generation.expired ? "expired" : managerClosed ? "closed" : "drained";
		}
		if (generation.expired || managerClosed) {
			for (GenerationLease lease : leases) {
				lease.expire();
			}
		}
		generation.client.close();
		this.metrics.recordGenerationRetirement(outcome);
		synchronized (this) {
			this.retiring.remove(generation);
			this.notifyAll();
		}
	}

	synchronized boolean isClosed() {
		return this.closed;
	}

	private static final class Generation {

		private final long id;

		private final EasyRedisClient client;

		private long references;

		private final Set<GenerationLease> leases = new HashSet<>();

		private boolean retiring;

		private boolean expired;

		private boolean closed;

		private Generation(long id, EasyRedisClient client) {
			this.id = id;
			this.client = client;
		}

	}

}

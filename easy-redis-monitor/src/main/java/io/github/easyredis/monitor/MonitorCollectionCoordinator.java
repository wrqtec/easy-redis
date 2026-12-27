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
package io.github.easyredis.monitor;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared bounded executor; a timed-out probe holds its permit until its thread actually
 * exits.
 */
final class MonitorCollectionCoordinator<T> implements AutoCloseable {

	private final MonitorCollectionSettings settings;

	private final Clock clock;

	private final Map<String, Job<T>> jobs = new ConcurrentHashMap<>();

	private final Semaphore permits;

	private final ScheduledExecutorService scheduler;

	private final ExecutorService workers;

	private final AtomicBoolean started = new AtomicBoolean();

	private final AtomicBoolean closed = new AtomicBoolean();

	MonitorCollectionCoordinator(MonitorCollectionSettings settings) {
		this(settings, Clock.systemUTC());
	}

	MonitorCollectionCoordinator(MonitorCollectionSettings settings, Clock clock) {
		this.settings = Objects.requireNonNull(settings, "settings must not be null");
		this.clock = Objects.requireNonNull(clock, "clock must not be null");
		this.permits = new Semaphore(settings.getMaxConcurrent());
		this.scheduler = Executors.newSingleThreadScheduledExecutor(new MonitorThreadFactory("scheduler"));
		this.workers = Executors.newFixedThreadPool(settings.getMaxConcurrent(), new MonitorThreadFactory("worker"));
	}

	void register(String name, MonitorProbe<T> probe) {
		Objects.requireNonNull(name, "name must not be null");
		Objects.requireNonNull(probe, "probe must not be null");
		if (this.started.get() || this.closed.get()) {
			throw new IllegalStateException("monitor collection has already started or closed");
		}
		if (this.jobs.putIfAbsent(name, new Job<>(probe)) != null) {
			throw new IllegalArgumentException("duplicate monitor instance: " + name);
		}
	}

	void start() {
		if (!this.started.compareAndSet(false, true)) {
			throw new IllegalStateException("monitor collection has already started");
		}
		try {
			if (this.settings.isCritical()) {
				for (Map.Entry<String, Job<T>> entry : this.jobs.entrySet()) {
					Run<T> run = attempt(entry.getValue());
					if (run == null) {
						throw new IllegalStateException("critical monitor collection could not acquire its budget");
					}
					await(run);
					if (run.failure != null) {
						throw new IllegalStateException("critical monitor collection failed for " + entry.getKey()
								+ ": " + run.failure.getClass().getSimpleName());
					}
				}
			}
			long initialDelay = this.settings.isCritical() ? this.settings.getInterval().toMillis() : 0L;
			for (Job<T> job : this.jobs.values()) {
				this.scheduler.scheduleWithFixedDelay(() -> attempt(job), initialDelay,
						this.settings.getInterval().toMillis(), TimeUnit.MILLISECONDS);
			}
		}
		catch (RuntimeException ex) {
			close();
			throw ex;
		}
	}

	Set<String> instanceNames() {
		return Collections.unmodifiableSet(new TreeSet<>(this.jobs.keySet()));
	}

	CollectionSnapshot<T> snapshot(String name) {
		Job<T> job = this.jobs.get(name);
		return (job != null) ? job.snapshot : null;
	}

	int availablePermits() {
		return this.permits.availablePermits();
	}

	private Run<T> attempt(Job<T> job) {
		if (this.closed.get() || !job.inFlight.compareAndSet(false, true)) {
			return null;
		}
		Run<T> run = new Run<>();
		try {
			this.workers.execute(() -> execute(job, run));
			this.scheduler.schedule(() -> timeout(job, run), this.settings.getTimeout().toMillis(),
					TimeUnit.MILLISECONDS);
			return run;
		}
		catch (RuntimeException ex) {
			job.inFlight.set(false);
			throw ex;
		}
	}

	private void execute(Job<T> job, Run<T> run) {
		boolean acquired = false;
		try {
			this.permits.acquire();
			acquired = true;
			if (!run.completed.get() && !this.closed.get()) {
				T value = job.probe.collect();
				if (run.completed.compareAndSet(false, true)) {
					Instant now = this.clock.instant();
					job.snapshot = new CollectionSnapshot<>(CollectionSnapshot.Status.UP, value, now, now, null);
					run.done.countDown();
				}
			}
		}
		catch (Throwable ex) {
			completeFailure(job, run, ex);
		}
		finally {
			job.inFlight.set(false);
			if (acquired) {
				this.permits.release();
			}
		}
	}

	private void timeout(Job<T> job, Run<T> run) {
		completeFailure(job, run, new TimeoutException("monitor collection exceeded its timeout"));
	}

	private void completeFailure(Job<T> job, Run<T> run, Throwable failure) {
		if (!run.completed.compareAndSet(false, true)) {
			return;
		}
		CollectionSnapshot<T> previous = job.snapshot;
		job.snapshot = new CollectionSnapshot<>(CollectionSnapshot.Status.STALE, previous.getLastValue(),
				previous.getLastSuccess(), this.clock.instant(), failure.getClass().getSimpleName());
		run.failure = failure;
		run.done.countDown();
	}

	private static void await(Run<?> run) {
		boolean interrupted = false;
		while (true) {
			try {
				run.done.await();
				break;
			}
			catch (InterruptedException ex) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public void close() {
		if (!this.closed.compareAndSet(false, true)) {
			return;
		}
		this.scheduler.shutdownNow();
		this.workers.shutdownNow();
		for (Job<T> job : this.jobs.values()) {
			try {
				job.probe.close();
			}
			catch (Exception ex) {
				// Probe close is isolated from the remaining independent connections.
			}
		}
		try {
			this.workers.awaitTermination(this.settings.getTimeout().toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	private static final class Job<T> {

		private final MonitorProbe<T> probe;

		private final AtomicBoolean inFlight = new AtomicBoolean();

		private volatile CollectionSnapshot<T> snapshot = CollectionSnapshot.empty();

		private Job(MonitorProbe<T> probe) {
			this.probe = probe;
		}

	}

	private static final class Run<T> {

		private final AtomicBoolean completed = new AtomicBoolean();

		private final CountDownLatch done = new CountDownLatch(1);

		private volatile Throwable failure;

	}

	private static final class MonitorThreadFactory implements ThreadFactory {

		private final String role;

		private final AtomicInteger sequence = new AtomicInteger();

		private MonitorThreadFactory(String role) {
			this.role = role;
		}

		@Override
		public Thread newThread(Runnable runnable) {
			Thread thread = new Thread(runnable,
					"easyredis-monitor-" + this.role + "-" + this.sequence.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		}

	}

}

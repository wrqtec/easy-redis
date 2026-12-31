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
package io.github.easyredis.core.observability;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.key.KeyMasker;

/**
 * Bounded, asynchronous slow command log for one instance. The command hot path only
 * performs a threshold check, sampling, a per-command rate limit and a bounded queue
 * offer; the actual SLF4J output and {@link SlowCommandListener} notification happen on a
 * dedicated daemon dispatcher thread. When the queue is full the event is dropped and
 * counted — a slow-log storm must never slow down commands or grow memory without bound.
 *
 * @author Easy Redis contributors
 */
public final class SlowCommandLogger implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(SlowCommandLogger.class);

	private volatile SlowLogSettings settings;

	private final String instanceName;

	private final SlowCommandListener listener;

	private final ArrayBlockingQueue<SlowCommandEvent> queue;

	private final ConcurrentHashMap<String, Long> lastLoggedNanos = new ConcurrentHashMap<>();

	private final AtomicLong droppedCount = new AtomicLong();

	private final Thread dispatcher;

	private volatile boolean closed;

	/**
	 * Create the logger and start its dispatcher thread.
	 * @param settings slow log settings, never {@code null}
	 * @param instanceName logical instance name
	 * @param listener optional SPI listener, {@code null} for none
	 */
	public SlowCommandLogger(SlowLogSettings settings, String instanceName, SlowCommandListener listener) {
		if (settings == null) {
			throw new IllegalArgumentException("settings must not be null");
		}
		this.settings = settings;
		this.instanceName = instanceName;
		this.listener = listener;
		this.queue = new ArrayBlockingQueue<>(settings.getQueueCapacity());
		this.dispatcher = new Thread(this::dispatchLoop, "easyredis-slowlog-" + instanceName);
		this.dispatcher.setDaemon(true);
		this.dispatcher.start();
	}

	/**
	 * Replace the immutable hot-updateable logging settings. The bounded queue itself is
	 * deliberately unchanged.
	 * @param settings validated candidate settings
	 */
	public void updateSettings(SlowLogSettings settings) {
		this.settings = Objects.requireNonNull(settings, "settings");
	}

	/**
	 * Consider one command for slow logging. Cheap and non-blocking; safe to call from
	 * any thread including event loops.
	 * @param command short constant command label
	 * @param elapsed client-side latency
	 * @param maskedKeyPattern masked key pattern or fingerprint, {@code null} when the
	 * operation carried no key
	 * @return {@code true} when the event passed threshold, sampling and rate limiting
	 * and was handed to the dispatcher (or dropped-counted because the queue is full)
	 */
	public boolean maybeLog(String command, Duration elapsed, String maskedKeyPattern) {
		SlowLogSettings settings = this.settings;
		if (!isSlow(settings, elapsed)) {
			return false;
		}
		return maybeLogSlow(command, elapsed, settings, () -> maskedKeyPattern);
	}

	/**
	 * Consider one logical key for slow logging without fingerprinting it on the normal
	 * command path. The original key is used only inside the event-materialization
	 * lambda, after threshold, sampling and rate-limit checks; the event receives the
	 * same opaque {@code hash:xxxxxxxx} detail as the existing masked-detail path.
	 * @param command short constant command label
	 * @param elapsed client-side latency
	 * @param logicalKey original logical key, never included in the event
	 * @return {@code true} when the event passed threshold, sampling and rate limiting
	 * and was handed to the dispatcher (or dropped-counted because the queue is full)
	 */
	public boolean maybeLogLogicalKey(String command, Duration elapsed, String logicalKey) {
		SlowLogSettings settings = this.settings;
		if (!isSlow(settings, elapsed)) {
			return false;
		}
		return maybeLogSlow(command, elapsed, settings, () -> KeyMasker.fingerprint("hash", logicalKey));
	}

	/**
	 * Nanosecond variant of {@link #maybeLog(String, Duration, String)} that avoids a
	 * duration allocation before threshold, sampling and rate-limit checks.
	 * @param command short constant command label
	 * @param elapsedNanos client-side latency in nanoseconds
	 * @param maskedKeyPattern masked key pattern or fingerprint, {@code null} for none
	 * @return whether the event was handed to the bounded dispatcher
	 */
	public boolean maybeLog(String command, long elapsedNanos, String maskedKeyPattern) {
		SlowLogSettings settings = this.settings;
		if (!isSlow(settings, elapsedNanos)) {
			return false;
		}
		return maybeLogSlow(command, elapsedNanos, settings, () -> maskedKeyPattern);
	}

	/**
	 * Nanosecond variant of {@link #maybeLogLogicalKey(String, Duration, String)}; the
	 * logical key is still fingerprinted only after all eligibility checks.
	 * @param command short constant command label
	 * @param elapsedNanos client-side latency in nanoseconds
	 * @param logicalKey original logical key, never included in the event
	 * @return whether the event was handed to the bounded dispatcher
	 */
	public boolean maybeLogLogicalKey(String command, long elapsedNanos, String logicalKey) {
		SlowLogSettings settings = this.settings;
		if (!isSlow(settings, elapsedNanos)) {
			return false;
		}
		return maybeLogSlow(command, elapsedNanos, settings, () -> KeyMasker.fingerprint("hash", logicalKey));
	}

	private boolean isSlow(SlowLogSettings settings, Duration elapsed) {
		return !this.closed && settings.isEnabled() && elapsed.compareTo(settings.getThreshold()) >= 0;
	}

	private boolean isSlow(SlowLogSettings settings, long elapsedNanos) {
		return !this.closed && settings.isEnabled() && elapsedNanos >= settings.getThreshold().toNanos();
	}

	private boolean maybeLogSlow(String command, Duration elapsed, SlowLogSettings settings, Supplier<String> detail) {
		if (!passSamplingAndRateLimit(command, settings)) {
			return false;
		}
		return offer(command, elapsed, detail);
	}

	private boolean maybeLogSlow(String command, long elapsedNanos, SlowLogSettings settings, Supplier<String> detail) {
		if (!passSamplingAndRateLimit(command, settings)) {
			return false;
		}
		return offer(command, Duration.ofNanos(elapsedNanos), detail);
	}

	private boolean passSamplingAndRateLimit(String command, SlowLogSettings settings) {
		if (settings.getSampleRate() < 1.0d && ThreadLocalRandomHolder.nextDouble() >= settings.getSampleRate()) {
			return false;
		}
		return passRateLimit(command, settings);
	}

	private boolean offer(String command, Duration elapsed, Supplier<String> detail) {
		SlowCommandEvent event = SlowCommandEvent.of(this.instanceName, command, elapsed, detail.get(), Instant.now());
		if (!this.queue.offer(event)) {
			this.droppedCount.incrementAndGet();
		}
		return true;
	}

	/**
	 * @return events dropped because the bounded queue was full
	 */
	public long getDroppedCount() {
		return this.droppedCount.get();
	}

	@Override
	public void close() {
		this.closed = true;
		this.dispatcher.interrupt();
		try {
			this.dispatcher.join(TimeUnit.SECONDS.toMillis(5));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	private boolean passRateLimit(String command, SlowLogSettings settings) {
		long minIntervalNanos = settings.getMinIntervalPerCommand().toNanos();
		if (minIntervalNanos <= 0) {
			return true;
		}
		long now = System.nanoTime();
		Long last = this.lastLoggedNanos.get(command);
		if (last != null && now - last < minIntervalNanos) {
			return false;
		}
		// Command labels are bounded constants, so this map stays small.
		this.lastLoggedNanos.put(command, now);
		return true;
	}

	private void dispatchLoop() {
		while (!this.closed || !this.queue.isEmpty()) {
			SlowCommandEvent event;
			try {
				event = this.queue.poll(100, TimeUnit.MILLISECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				event = this.queue.poll();
				if (event == null) {
					return;
				}
			}
			if (event == null) {
				continue;
			}
			try {
				log.warn("slow redis command: {}", event);
			}
			catch (RuntimeException ex) {
				// A logging framework failure must never kill the dispatcher.
			}
			if (this.listener != null) {
				try {
					this.listener.onSlowCommand(event);
				}
				catch (RuntimeException ex) {
					// Listener failures are isolated: they must not affect commands,
					// the SLF4J output or subsequent events.
				}
			}
		}
	}

	/**
	 * Lazy holder so the {@code ThreadLocalRandom} class is only initialized when
	 * sampling below 1.0 is actually configured.
	 */
	private static final class ThreadLocalRandomHolder {

		private ThreadLocalRandomHolder() {
		}

		static double nextDouble() {
			return java.util.concurrent.ThreadLocalRandom.current().nextDouble();
		}

	}

}

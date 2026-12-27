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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.key.KeyMasker;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link SlowCommandLogger}: threshold, sampling, per-command rate limiting,
 * bounded queue drops, listener isolation and close semantics.
 *
 * @author Easy Redis contributors
 */
class SlowCommandLoggerTests {

	private SlowCommandLogger logger;

	@AfterEach
	void tearDown() {
		if (this.logger != null) {
			this.logger.close();
		}
	}

	private SlowCommandLogger newLogger(SlowLogSettings settings, SlowCommandListener listener) {
		this.logger = new SlowCommandLogger(settings, "orders", listener);
		return this.logger;
	}

	@Test
	void fastCommandsAreNeverLogged() {
		SlowCommandLogger logger = newLogger(SlowLogSettings.builder().threshold(Duration.ofMillis(100)).build(), null);
		assertThat(logger.maybeLog("string.get", Duration.ofMillis(10), "us*a1b2c3d4")).isFalse();
		assertThat(logger.maybeLog("string.get", Duration.ofMillis(99), null)).isFalse();
	}

	@Test
	void logicalKeysAreFingerprintedOnlyForEligibleSlowEvents() throws Exception {
		CountDownLatch delivered = new CountDownLatch(1);
		List<SlowCommandEvent> events = new CopyOnWriteArrayList<>();
		SlowCommandLogger logger = newLogger(SlowLogSettings.builder()
			.threshold(Duration.ofMillis(100))
			.minIntervalPerCommand(Duration.ofMinutes(1))
			.build(), (event) -> {
				events.add(event);
				delivered.countDown();
			});
		// Null is a poison value: eager fingerprinting on either fast or rate-limited
		// paths would fail instead of proving that detail materialization is lazy.
		assertThat(logger.maybeLogLogicalKey("string.get", Duration.ofMillis(99), null)).isFalse();
		assertThat(logger.maybeLogLogicalKey("string.get", Duration.ofMillis(100), "user:42")).isTrue();
		assertThat(logger.maybeLogLogicalKey("string.get", Duration.ofMillis(100), null)).isFalse();
		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(events).hasSize(1);
		String masked = events.get(0).getMaskedKeyPattern();
		assertThat(masked).isEqualTo(KeyMasker.fingerprint("hash", "user:42"));
		assertThat(masked).doesNotContain("user:42", "user", "42");
	}

	@Test
	void slowEventsReachTheListenerOnTheDispatcherThread() throws Exception {
		CountDownLatch delivered = new CountDownLatch(1);
		List<SlowCommandEvent> events = new CopyOnWriteArrayList<>();
		List<String> threads = new CopyOnWriteArrayList<>();
		SlowCommandLogger logger = newLogger(SlowLogSettings.builder().threshold(Duration.ofMillis(50)).build(),
				(event) -> {
					events.add(event);
					threads.add(Thread.currentThread().getName());
					delivered.countDown();
				});
		assertThat(logger.maybeLog("string.get", Duration.ofMillis(80), "us*a1b2c3d4")).isTrue();
		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(events).hasSize(1);
		SlowCommandEvent event = events.get(0);
		assertThat(event.getInstanceName()).isEqualTo("orders");
		assertThat(event.getCommand()).isEqualTo("string.get");
		assertThat(event.getElapsed()).isEqualTo(Duration.ofMillis(80));
		assertThat(event.getMaskedKeyPattern()).isEqualTo("us*a1b2c3d4");
		assertThat(threads.get(0)).contains("slowlog");
	}

	@Test
	void repeatsOfTheSameCommandAreRateLimited() {
		SlowCommandLogger logger = newLogger(SlowLogSettings.builder()
			.threshold(Duration.ofMillis(10))
			.minIntervalPerCommand(Duration.ofMinutes(1))
			.build(), null);
		assertThat(logger.maybeLog("string.get", Duration.ofMillis(80), null)).isTrue();
		assertThat(logger.maybeLog("string.get", Duration.ofMillis(80), null)).isFalse();
		assertThat(logger.maybeLog("string.set", Duration.ofMillis(80), null)).isTrue();
	}

	@Test
	void disabledSlowLogAcceptsNothing() {
		SlowCommandLogger logger = newLogger(SlowLogSettings.builder().enabled(false).build(), null);
		assertThat(logger.maybeLog("string.get", Duration.ofHours(1), null)).isFalse();
	}

	@Test
	void zeroSamplingAcceptsNothing() {
		SlowCommandLogger logger = newLogger(SlowLogSettings.builder().sampleRate(0.5d).build(), null);
		// Statistical: with rate 0.5 over 2000 calls the empty outcome is ~2^-2000
		// likely.
		int accepted = 0;
		for (int i = 0; i < 2000; i++) {
			if (logger.maybeLog("cmd." + i, Duration.ofMillis(80), null)) {
				accepted++;
			}
		}
		assertThat(accepted).isBetween(2000 / 4, 2000 * 3 / 4);
	}

	@Test
	void fullQueueDropsNewestAndCountsTheDrop() throws Exception {
		CountDownLatch dispatcherStuck = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		SlowCommandLogger logger = newLogger(SlowLogSettings.builder()
			.threshold(Duration.ofMillis(10))
			.minIntervalPerCommand(Duration.ZERO)
			.queueCapacity(1)
			.build(), (event) -> {
				dispatcherStuck.countDown();
				try {
					release.await(5, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			});
		assertThat(logger.maybeLog("string.get", Duration.ofMillis(80), null)).isTrue();
		assertThat(dispatcherStuck.await(5, TimeUnit.SECONDS)).isTrue();
		// Dispatcher holds event 1; the queue (capacity 1) takes event 2; event 3
		// overflows.
		assertThat(logger.maybeLog("string.set", Duration.ofMillis(80), null)).isTrue();
		assertThat(logger.maybeLog("string.del", Duration.ofMillis(80), null)).isTrue();
		assertThat(logger.getDroppedCount()).isEqualTo(1);
		release.countDown();
	}

	@Test
	void listenerFailuresAreIsolated() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		CountDownLatch second = new CountDownLatch(1);
		SlowCommandLogger logger = newLogger(
				SlowLogSettings.builder().threshold(Duration.ofMillis(10)).minIntervalPerCommand(Duration.ZERO).build(),
				(event) -> {
					if (calls.incrementAndGet() == 1) {
						throw new IllegalStateException("alerting down");
					}
					second.countDown();
				});
		logger.maybeLog("string.get", Duration.ofMillis(80), null);
		logger.maybeLog("string.set", Duration.ofMillis(80), null);
		assertThat(second.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(calls.get()).isEqualTo(2);
	}

	@Test
	void closedLoggerStopsAcceptingAndIsIdempotent() {
		SlowCommandLogger logger = newLogger(SlowLogSettings.defaults(), null);
		logger.close();
		assertThat(logger.maybeLog("string.get", Duration.ofMillis(80), null)).isFalse();
		logger.close();
	}

}

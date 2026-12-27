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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.exception.BackpressureTimeoutException;
import io.github.easyredis.core.exception.QueueFullException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link BackpressureGuard}.
 *
 * @author Easy Redis contributors
 */
class BackpressureGuardTests {

	private static BackpressureGuard guard(int inFlight, int waiting, long bytes) {
		return new BackpressureGuard(CapacitySettings.builder()
			.maxInFlight(inFlight)
			.maxWaitingCallers(waiting)
			.maxQueuedBytes(bytes)
			.build(), "cache");
	}

	@Test
	void immediateAcquireDoesNotConsumeWaitingCallerBudget() {
		BackpressureGuard guard = guard(1, 1, 1024);
		BackpressureGuard.Permit permit = guard.acquire(Duration.ofSeconds(1));
		assertThat(guard.getAvailablePermits()).isZero();
		assertThat(guard.getWaitingCallers()).isZero();
		permit.close();
		assertThat(guard.getAvailablePermits()).isEqualTo(1);
	}

	@Test
	void permitsAreBoundedAndReturnedOnClose() {
		BackpressureGuard guard = guard(2, 10, 1024);
		BackpressureGuard.Permit first = guard.acquire(Duration.ofSeconds(1));
		BackpressureGuard.Permit second = guard.acquire(Duration.ofSeconds(1));
		assertThat(guard.getAvailablePermits()).isZero();
		assertThatThrownBy(() -> guard.acquire(Duration.ofMillis(20))).isInstanceOf(BackpressureTimeoutException.class)
			.hasMessageContaining("ER-BP");
		first.close();
		assertThat(guard.getAvailablePermits()).isEqualTo(1);
		second.close();
	}

	@Test
	void queueWaitIsSeparateFromCommandTimeout() {
		BackpressureGuard guard = guard(1, 10, 1024);
		guard.acquire(Duration.ofSeconds(1));
		long start = System.nanoTime();
		assertThatThrownBy(() -> guard.acquire(Duration.ofMillis(100)))
			.isInstanceOf(BackpressureTimeoutException.class);
		long waitedMillis = (System.nanoTime() - start) / 1_000_000;
		assertThat(waitedMillis).isLessThan(2000);
	}

	@Test
	void waitingCallersBoundFailsFast() throws Exception {
		BackpressureGuard guard = guard(1, 1, 1024);
		BackpressureGuard.Permit held = guard.acquire(Duration.ofSeconds(5));
		CountDownLatch blockedWaiting = new CountDownLatch(1);
		Thread waiter = new Thread(() -> {
			try {
				blockedWaiting.countDown();
				guard.acquire(Duration.ofSeconds(5));
			}
			catch (RuntimeException ex) {
				// waiter may itself time out; irrelevant to this assertion
			}
		});
		waiter.start();
		assertThat(blockedWaiting.await(2, TimeUnit.SECONDS)).isTrue();
		Thread.sleep(50);
		assertThat(guard.getWaitingCallers()).isEqualTo(1);
		assertThatThrownBy(() -> guard.acquire(Duration.ofMillis(10))).isInstanceOf(QueueFullException.class)
			.hasMessageContaining("waiting-callers");
		assertThat(guard.getWaitingCallers()).isEqualTo(1);
		held.close();
		waiter.join(3000);
		assertThat(waiter.isAlive()).isFalse();
		assertThat(guard.getWaitingCallers()).isZero();
	}

	@Test
	void queuedBytesBoundFailsFastAndIsReleased() {
		BackpressureGuard guard = guard(10, 10, 100);
		BackpressureGuard.Permit permit = guard.acquire(Duration.ofSeconds(1), 60);
		assertThat(guard.getQueuedBytes()).isEqualTo(60);
		assertThatThrownBy(() -> guard.acquire(Duration.ofSeconds(1), 50)).isInstanceOf(QueueFullException.class)
			.hasMessageContaining("queued-bytes");
		permit.close();
		assertThat(guard.getQueuedBytes()).isZero();
		guard.acquire(Duration.ofSeconds(1), 100).close();
		assertThat(guard.getQueuedBytes()).isZero();
	}

	@Test
	void failedAcquireReturnsByteReservation() {
		BackpressureGuard guard = guard(1, 10, 1000);
		guard.acquire(Duration.ofSeconds(1), 10);
		assertThatThrownBy(() -> guard.acquire(Duration.ofMillis(20), 100))
			.isInstanceOf(BackpressureTimeoutException.class);
		assertThat(guard.getQueuedBytes()).isEqualTo(10);
	}

	@Test
	void permitCloseIsIdempotent() {
		BackpressureGuard guard = guard(1, 10, 100);
		BackpressureGuard.Permit permit = guard.acquire(Duration.ofSeconds(1), 50);
		permit.close();
		permit.close();
		assertThat(guard.getAvailablePermits()).isEqualTo(1);
		assertThat(guard.getQueuedBytes()).isZero();
	}

	@Test
	void invalidArgumentsAreRejected() {
		BackpressureGuard guard = guard(1, 1, 1);
		assertThatThrownBy(() -> guard.acquire(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> guard.acquire(Duration.ofSeconds(1), -1)).isInstanceOf(IllegalArgumentException.class);
	}

}

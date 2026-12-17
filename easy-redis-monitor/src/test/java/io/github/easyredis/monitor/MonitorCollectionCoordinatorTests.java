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

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class MonitorCollectionCoordinatorTests {

	@Test
	void settingsHaveBoundedDefaultsAndRejectInvalidBudgets() {
		MonitorCollectionSettings settings = MonitorCollectionSettings.builder().build();
		assertThat(settings.getInterval()).isEqualTo(Duration.ofSeconds(10));
		assertThat(settings.getTimeout()).isEqualTo(Duration.ofSeconds(2));
		assertThat(settings.getMaxConcurrent()).isEqualTo(2);
		assertThat(settings.isCritical()).isFalse();
		assertThatIllegalArgumentException()
			.isThrownBy(() -> MonitorCollectionSettings.builder().maxConcurrent(0).build());
		assertThatIllegalArgumentException()
			.isThrownBy(() -> MonitorCollectionSettings.builder().timeout(Duration.ZERO).build());
	}

	@Test
	void nonCriticalCollectionPublishesAnUpSnapshot() {
		MonitorCollectionCoordinator<String> coordinator = new MonitorCollectionCoordinator<>(settings(false, 1, 1000));
		try {
			coordinator.register("main", () -> "value");
			coordinator.start();
			await(() -> coordinator.snapshot("main").getStatus() == CollectionSnapshot.Status.UP);
			assertThat(coordinator.snapshot("main").getLastValue()).isEqualTo("value");
			assertThat(coordinator.snapshot("main").getErrorType()).isNull();
		}
		finally {
			coordinator.close();
		}
	}

	@Test
	void eachInstanceIsSingleFlight() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		CountDownLatch release = new CountDownLatch(1);
		MonitorCollectionCoordinator<String> coordinator = new MonitorCollectionCoordinator<>(settings(false, 2, 20));
		try {
			coordinator.register("main", () -> {
				calls.incrementAndGet();
				release.await(150, TimeUnit.MILLISECONDS);
				return "value";
			});
			coordinator.start();
			await(() -> calls.get() == 1);
			Thread.sleep(80);
			assertThat(calls).hasValue(1);
			release.countDown();
			await(() -> calls.get() >= 2);
		}
		finally {
			release.countDown();
			coordinator.close();
		}
	}

	@Test
	void globalConcurrencyBudgetIsSharedAcrossInstances() {
		AtomicInteger active = new AtomicInteger();
		AtomicInteger maximum = new AtomicInteger();
		MonitorCollectionCoordinator<String> coordinator = new MonitorCollectionCoordinator<>(settings(false, 1, 20));
		try {
			MonitorProbe<String> probe = () -> {
				int current = active.incrementAndGet();
				maximum.accumulateAndGet(current, Math::max);
				Thread.sleep(15);
				active.decrementAndGet();
				return "value";
			};
			coordinator.register("one", probe);
			coordinator.register("two", probe);
			coordinator.start();
			await(() -> coordinator.snapshot("one").getStatus() == CollectionSnapshot.Status.UP
					&& coordinator.snapshot("two").getStatus() == CollectionSnapshot.Status.UP);
			assertThat(maximum).hasValue(1);
		}
		finally {
			coordinator.close();
		}
	}

	@Test
	void timeoutKeepsLastValueAndHoldsThePermitUntilTheProbeExits() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		CountDownLatch release = new CountDownLatch(1);
		MonitorCollectionCoordinator<String> coordinator = new MonitorCollectionCoordinator<>(settings(false, 1, 1000));
		try {
			coordinator.register("main", () -> {
				if (calls.incrementAndGet() == 1) {
					return "last-good";
				}
				release.await();
				return "late";
			});
			coordinator.start();
			await(() -> coordinator.snapshot("main").getStatus() == CollectionSnapshot.Status.UP);
			await(() -> coordinator.snapshot("main").getStatus() == CollectionSnapshot.Status.STALE);
			assertThat(coordinator.snapshot("main").getLastValue()).isEqualTo("last-good");
			assertThat(coordinator.snapshot("main").getErrorType()).isEqualTo("TimeoutException");
			assertThat(coordinator.availablePermits()).isZero();
			release.countDown();
			await(() -> coordinator.availablePermits() == 1);
			assertThat(coordinator.snapshot("main").getLastValue()).isEqualTo("last-good");
		}
		finally {
			release.countDown();
			coordinator.close();
		}
	}

	@Test
	void criticalFailureFailsStartupAndClosesTheProbe() {
		AtomicBoolean closed = new AtomicBoolean();
		MonitorCollectionCoordinator<String> coordinator = new MonitorCollectionCoordinator<>(settings(true, 1, 1000));
		coordinator.register("main", new MonitorProbe<String>() {
			@Override
			public String collect() {
				throw new IllegalStateException("private server detail");
			}

			@Override
			public void close() {
				closed.set(true);
			}
		});
		assertThatIllegalStateException().isThrownBy(coordinator::start)
			.withMessage("critical monitor collection failed for main: IllegalStateException");
		assertThat(closed).isTrue();
	}

	private static MonitorCollectionSettings settings(boolean critical, int maxConcurrent, long intervalMillis) {
		return MonitorCollectionSettings.builder()
			.critical(critical)
			.maxConcurrent(maxConcurrent)
			.interval(Duration.ofMillis(intervalMillis))
			.timeout(Duration.ofMillis(25))
			.build();
	}

	private static void await(Check check) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
		while (!check.evaluate() && System.nanoTime() < deadline) {
			try {
				Thread.sleep(5);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
		assertThat(check.evaluate()).isTrue();
	}

	interface Check {

		boolean evaluate();

	}

}

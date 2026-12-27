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

package io.github.easyredis.testsupport.redis.internal;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.testsupport.redis.RedisTimeoutException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InternalResourceTests {

	@Test
	void timedOperationIsInterruptedAndFailsWithinDeadline() {
		long started = System.nanoTime();
		assertThatThrownBy(() -> BoundedExecutor.run("slow test", Duration.ofMillis(100), new Runnable() {
			@Override
			public void run() {
				try {
					Thread.sleep(5000);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}
		})).isInstanceOf(RedisTimeoutException.class).hasMessageContaining("slow test");
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
	}

	@Test
	void pollingHasAnOverallDeadline() {
		assertThatThrownBy(() -> BoundedExecutor.await("never ready", Duration.ofMillis(150), Duration.ofMillis(20),
				new Callable<Boolean>() {
					@Override
					public Boolean call() {
						return false;
					}
				}))
			.isInstanceOf(RedisTimeoutException.class)
			.hasMessageContaining("never ready");
	}

	@Test
	void pollIntervalDoesNotShortenTheConditionDeadline() {
		assertThat(BoundedExecutor.await("slow but ready", Duration.ofSeconds(1), Duration.ofMillis(10),
				new Callable<Boolean>() {
					@Override
					public Boolean call() throws Exception {
						Thread.sleep(40);
						return true;
					}
				}))
			.isTrue();
	}

	@Test
	void resourcesCloseInReverseOrderCaptureLogsAndCloseOnlyOnce() throws Exception {
		ResourceStack stack = new ResourceStack();
		List<String> events = new ArrayList<>();
		AtomicBoolean closed = new AtomicBoolean();
		stack.register("first", closeable(events, "close-first", closed), new Callable<String>() {
			@Override
			public String call() {
				return "first log";
			}
		});
		stack.register("second", closeable(events, "close-second", new AtomicBoolean()), null);
		assertThat(stack.captureLogs(Duration.ofMillis(100))).containsOnlyKeys("first")
			.containsEntry("first", "first log");
		assertThat(stack.closeReverse(Duration.ofMillis(100))).isEmpty();
		assertThat(stack.closeReverse(Duration.ofMillis(100))).isEmpty();
		assertThat(events).containsExactly("close-second", "close-first");
		assertThat(closed).isTrue();
		assertThatThrownBy(() -> stack.register("late", closeable(events, "late", new AtomicBoolean()), null))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void concurrentCloseRunsTheCleanupOnceAndSharesTheOutcome() throws Exception {
		final ConcurrentCloseGuard guard = new ConcurrentCloseGuard();
		final java.util.concurrent.atomic.AtomicInteger closes = new java.util.concurrent.atomic.AtomicInteger();
		final java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
		final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
		final List<Throwable> failures = java.util.Collections.synchronizedList(new ArrayList<Throwable>());
		Runnable action = new Runnable() {
			@Override
			public void run() {
				closes.incrementAndGet();
				entered.countDown();
				try {
					release.await();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}
		};
		Thread first = closingThread(guard, action, failures);
		first.start();
		assertThat(entered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
		Thread second = closingThread(guard, new Runnable() {
			@Override
			public void run() {
				closes.incrementAndGet();
			}
		}, failures);
		second.start();
		release.countDown();
		first.join();
		second.join();
		assertThat(failures).isEmpty();
		assertThat(closes).hasValue(1);
		assertThat(guard.isRunning()).isFalse();
		guard.close("late close", Duration.ofMillis(200), new Runnable() {
			@Override
			public void run() {
				closes.incrementAndGet();
			}
		});
		assertThat(closes).hasValue(1);
	}

	@Test
	void concurrentClosePropagatesCleanupErrors() {
		final ConcurrentCloseGuard guard = new ConcurrentCloseGuard();
		assertThatThrownBy(() -> guard.close("failing close", Duration.ofMillis(200), new Runnable() {
			@Override
			public void run() {
				throw new IllegalStateException("cleanup failed");
			}
		})).isInstanceOf(IllegalStateException.class).hasMessageContaining("cleanup failed");
		assertThatThrownBy(() -> guard.close("second close", Duration.ofMillis(200), new Runnable() {
			@Override
			public void run() {
			}
		})).isInstanceOf(IllegalStateException.class).hasMessageContaining("cleanup failed");
	}

	@Test
	void digestRedisImageKeepsTheTagMajorForVersionedTopologyOptions() {
		assertThat(DockerTopologyFactory.redisMajorVersion("redis:5.0.14-alpine@sha256:0123456789abcdef")).isEqualTo(5);
		assertThat(DockerTopologyFactory.redisMajorVersion("registry.example.com/cache/redis:6.2.14@sha256:abc"))
			.isEqualTo(6);
		assertThat(DockerTopologyFactory.redisMajorVersion("redis:7")).isEqualTo(7);
		assertThat(DockerTopologyFactory.redisMajorVersion("redis:latest")).isEqualTo(Integer.MAX_VALUE);
	}

	private static Thread closingThread(final ConcurrentCloseGuard guard, final Runnable action,
			final List<Throwable> failures) {
		return new Thread(new Runnable() {
			@Override
			public void run() {
				try {
					guard.close("concurrent close", Duration.ofSeconds(2), action);
				}
				catch (Throwable ex) {
					failures.add(ex);
				}
			}
		});
	}

	private static AutoCloseable closeable(List<String> events, String event, AtomicBoolean closed) {
		return new AutoCloseable() {
			@Override
			public void close() {
				if (!closed.compareAndSet(false, true)) {
					throw new IllegalStateException("already closed");
				}
				events.add(event);
			}
		};
	}

}

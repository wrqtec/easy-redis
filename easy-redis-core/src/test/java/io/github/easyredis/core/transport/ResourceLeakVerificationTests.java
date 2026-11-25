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

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import io.lettuce.core.RedisConnectionException;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Resource-leak verification for the transport layer: repeated factory create/close
 * cycles — including failed connects and concurrent closes — must release every lettuce
 * worker thread. Assertions count live {@code lettuce-*} threads before and after instead
 * of sleeping a fixed grace period, so they are deterministic on any machine. No Redis
 * server or Docker is required: connection attempts target a port that is guaranteed
 * closed.
 *
 * @author Easy Redis contributors
 */
class ResourceLeakVerificationTests {

	private static final Duration THREAD_RELEASE_DEADLINE = Duration.ofSeconds(15);

	@Test
	void failedConnectThenCloseCyclesReleaseAllLettuceThreads() {
		long baseline = lettuceThreadCount();
		int port = unusedPort();
		for (int cycle = 0; cycle < 3; cycle++) {
			EasyRedisClientResources resources = EasyRedisClientResources.owned(settings());
			LettuceConnectionFactory factory = new LettuceConnectionFactory(config(port), resources);
			// Redis is not running: the first use fails fast and the factory must
			// still release every resource on close.
			assertThatThrownBy(factory::validate).isInstanceOf(RedisConnectionException.class);
			factory.close();
			assertThat(resources.isShutdown()).isTrue();
		}
		awaitThreadsReleased(baseline, "create/failed-connect/close cycles");
	}

	@Test
	void sharedResourcesShutDownOnlyAfterTheLastFactoryCloses() {
		long baseline = lettuceThreadCount();
		int port = unusedPort();
		EasyRedisClientResources resources = EasyRedisClientResources.owned(settings());
		LettuceConnectionFactory first = new LettuceConnectionFactory(config(port), resources);
		LettuceConnectionFactory second = new LettuceConnectionFactory(config(port), resources);
		assertThatThrownBy(first::validate).isInstanceOf(RedisConnectionException.class);
		first.close();
		// the second factory still holds a reference: no shutdown yet
		assertThat(resources.isShutdown()).isFalse();
		assertThatThrownBy(second::validate).isInstanceOf(RedisConnectionException.class);
		second.close();
		assertThat(resources.isShutdown()).isTrue();
		awaitThreadsReleased(baseline, "shared-resources factories");
	}

	@Test
	void concurrentCloseIsSingleFlightAndLeavesNoThreadsBehind() throws Exception {
		long baseline = lettuceThreadCount();
		int port = unusedPort();
		EasyRedisClientResources resources = EasyRedisClientResources.owned(settings());
		LettuceConnectionFactory factory = new LettuceConnectionFactory(config(port), resources);
		assertThatThrownBy(factory::validate).isInstanceOf(RedisConnectionException.class);
		int closers = 8;
		CountDownLatch ready = new CountDownLatch(closers);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(closers);
		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < closers; i++) {
				futures.add(pool.submit(new Callable<Void>() {
					@Override
					public Void call() throws Exception {
						ready.countDown();
						go.await();
						factory.close();
						return null;
					}
				}));
			}
			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> future : futures) {
				// no close call may throw, even racing seven others
				future.get(15, TimeUnit.SECONDS);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(resources.isShutdown()).isTrue();
		awaitThreadsReleased(baseline, "concurrent close");
	}

	/**
	 * Count live threads owned by lettuce (event loops, event executors, timer).
	 * @return number of live threads whose name starts with {@code lettuce-}
	 */
	private static long lettuceThreadCount() {
		return Thread.getAllStackTraces()
			.keySet()
			.stream()
			.filter(Thread::isAlive)
			.map(Thread::getName)
			.filter((name) -> name.startsWith("lettuce-"))
			.count();
	}

	/**
	 * Poll until the lettuce thread count is back at the baseline, failing with a clear
	 * message when the deadline elapses. This is a bounded wait on a deterministic
	 * condition, not a sleep-based guess.
	 * @param baseline thread count before the exercise
	 * @param scenario label for the failure message
	 */
	private static void awaitThreadsReleased(long baseline, String scenario) {
		BooleanSupplier released = () -> lettuceThreadCount() <= baseline;
		long deadlineNanos = System.nanoTime() + THREAD_RELEASE_DEADLINE.toNanos();
		while (System.nanoTime() < deadlineNanos) {
			if (released.getAsBoolean()) {
				return;
			}
			try {
				Thread.sleep(25L);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError("interrupted while waiting for lettuce threads to be released", ex);
			}
		}
		assertThat(lettuceThreadCount()).as("lettuce threads released after %s (baseline %d)", scenario, baseline)
			.isLessThanOrEqualTo(baseline);
	}

	/**
	 * Client-resources settings with a single thread per pool and a short shutdown so a
	 * leak is detected quickly.
	 * @return the settings
	 */
	private static ClientResourcesSettings settings() {
		return ClientResourcesSettings.builder()
			.ioThreads(1)
			.computationThreads(1)
			.shutdownTimeout(Duration.ofSeconds(2))
			.shutdownQuietPeriod(Duration.ofMillis(50))
			.build();
	}

	/**
	 * Instance config bound to a loopback port nothing listens on.
	 * @param port closed port
	 * @return the config
	 */
	private static EasyRedisInstanceConfig config(int port) {
		return EasyRedisInstanceConfig.builder("leak-check", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", port)))
			.connectTimeout(Duration.ofMillis(200))
			.commandTimeout(Duration.ofMillis(500))
			.build();
	}

	/**
	 * Reserve and release a port so the connect attempt is refused deterministically.
	 * @return a port that was free at call time
	 */
	private static int unusedPort() {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
		catch (IOException ex) {
			throw new IllegalStateException("no free loopback port available", ex);
		}
	}

}

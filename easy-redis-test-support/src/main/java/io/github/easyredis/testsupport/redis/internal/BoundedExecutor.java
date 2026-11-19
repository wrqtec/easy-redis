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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import io.github.easyredis.testsupport.redis.RedisTimeoutException;

/** Shared daemon executor preventing Docker and Netty calls from hanging a test JVM. */
public final class BoundedExecutor {

	private static final AtomicInteger THREAD_IDS = new AtomicInteger();

	private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool(new ThreadFactory() {
		@Override
		public Thread newThread(Runnable task) {
			Thread thread = new Thread(task, "easy-redis-test-" + THREAD_IDS.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		}
	});

	private BoundedExecutor() {
	}

	public static <T> T call(String operation, Duration timeout, Callable<T> action) {
		Future<T> future = EXECUTOR.submit(action);
		try {
			return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException ex) {
			future.cancel(true);
			throw new RedisTimeoutException(operation + " timed out after " + timeout.toMillis() + " ms", ex);
		}
		catch (InterruptedException ex) {
			future.cancel(true);
			Thread.currentThread().interrupt();
			throw new IllegalStateException(operation + " was interrupted", ex);
		}
		catch (ExecutionException ex) {
			Throwable cause = ex.getCause();
			if (cause instanceof RuntimeException) {
				throw (RuntimeException) cause;
			}
			if (cause instanceof Error) {
				throw (Error) cause;
			}
			throw new IllegalStateException(operation + " failed: " + cause.getMessage(), cause);
		}
	}

	/**
	 * Execute an operation whose late result owns a resource. If the caller times out but
	 * the action ignores interruption and eventually returns, the result is handed to the
	 * cleanup callback instead of being lost.
	 */
	public static <T> T callWithLateResult(String operation, Duration timeout, Callable<T> action,
			Consumer<T> lateResultHandler) {
		LateResult<T> state = new LateResult<>();
		Future<Void> future = EXECUTOR.submit(new Callable<Void>() {
			@Override
			public Void call() throws Exception {
				T value = action.call();
				boolean abandoned;
				synchronized (state) {
					abandoned = state.abandoned;
					if (!abandoned) {
						state.value = value;
						state.completed = true;
					}
				}
				if (abandoned) {
					cleanupLateResult(value, lateResultHandler);
				}
				return null;
			}
		});
		try {
			future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
			synchronized (state) {
				return state.value;
			}
		}
		catch (TimeoutException ex) {
			abandonLateResult(future, state, lateResultHandler);
			throw new RedisTimeoutException(operation + " timed out after " + timeout.toMillis() + " ms", ex);
		}
		catch (InterruptedException ex) {
			abandonLateResult(future, state, lateResultHandler);
			Thread.currentThread().interrupt();
			throw new IllegalStateException(operation + " was interrupted", ex);
		}
		catch (ExecutionException ex) {
			throw propagate(operation, ex.getCause());
		}
	}

	private static <T> void abandonLateResult(Future<?> future, LateResult<T> state, Consumer<T> lateResultHandler) {
		T completedValue = null;
		boolean completed;
		synchronized (state) {
			completed = state.completed;
			if (completed) {
				completedValue = state.value;
			}
			else {
				state.abandoned = true;
			}
		}
		future.cancel(true);
		if (completed) {
			T value = completedValue;
			EXECUTOR.submit(new Runnable() {
				@Override
				public void run() {
					cleanupLateResult(value, lateResultHandler);
				}
			});
		}
	}

	private static <T> void cleanupLateResult(T value, Consumer<T> lateResultHandler) {
		try {
			lateResultHandler.accept(value);
		}
		catch (RuntimeException | Error ignored) {
			// The original timeout is more useful than a secondary asynchronous cleanup
			// error.
		}
	}

	private static RuntimeException propagate(String operation, Throwable cause) {
		if (cause instanceof RuntimeException) {
			return (RuntimeException) cause;
		}
		if (cause instanceof Error) {
			throw (Error) cause;
		}
		return new IllegalStateException(operation + " failed: " + cause.getMessage(), cause);
	}

	private static final class LateResult<T> {

		private boolean abandoned;

		private boolean completed;

		private T value;

	}

	public static void run(String operation, Duration timeout, final Runnable action) {
		call(operation, timeout, new Callable<Void>() {
			@Override
			public Void call() {
				action.run();
				return null;
			}
		});
	}

	public static boolean await(String operation, Duration timeout, Duration pollInterval,
			Callable<Boolean> condition) {
		long deadline = System.nanoTime() + timeout.toNanos();
		Throwable lastFailure = null;
		while (System.nanoTime() < deadline) {
			long remainingMillis = Math.max(1L, (deadline - System.nanoTime()) / 1000000L);
			try {
				if (call(operation, Duration.ofMillis(remainingMillis), condition)) {
					return true;
				}
			}
			catch (RuntimeException ex) {
				lastFailure = ex;
			}
			long remainingSleep = Math.max(0L, (deadline - System.nanoTime()) / 1000000L);
			long sleepMillis = Math.min(Math.min(pollInterval.toMillis(), 250L), remainingSleep);
			if (sleepMillis == 0L) {
				break;
			}
			try {
				Thread.sleep(sleepMillis);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(operation + " was interrupted", ex);
			}
		}
		String detail = lastFailure == null ? "condition remained false" : lastFailure.getMessage();
		throw new RedisTimeoutException(operation + " was not ready within " + timeout.toMillis() + " ms: " + detail,
				lastFailure);
	}

}

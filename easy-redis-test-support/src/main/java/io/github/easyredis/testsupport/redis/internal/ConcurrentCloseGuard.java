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
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.github.easyredis.testsupport.redis.RedisTimeoutException;

/** Runs one close action and makes every concurrent caller await its final outcome. */
public final class ConcurrentCloseGuard {

	private final AtomicBoolean running = new AtomicBoolean(true);

	private final AtomicReference<FutureTask<Void>> closeTask = new AtomicReference<>();

	/** Return whether shutdown has not begun. */
	public boolean isRunning() {
		return this.running.get();
	}

	/**
	 * Execute or join the single close action, without interrupting it from a late
	 * caller.
	 */
	public void close(String operation, Duration waitTimeout, Runnable closeAction) {
		FutureTask<Void> candidate = new FutureTask<>(new Callable<Void>() {
			@Override
			public Void call() {
				ConcurrentCloseGuard.this.running.set(false);
				closeAction.run();
				return null;
			}
		});
		FutureTask<Void> task = this.closeTask.compareAndSet(null, candidate) ? candidate : this.closeTask.get();
		task.run();
		try {
			task.get(waitTimeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException ex) {
			throw new RedisTimeoutException(operation + " did not finish within " + waitTimeout.toMillis() + " ms", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(operation + " was interrupted while waiting for cleanup", ex);
		}
		catch (ExecutionException ex) {
			Throwable cause = ex.getCause();
			if (cause instanceof RuntimeException) {
				throw (RuntimeException) cause;
			}
			if (cause instanceof Error) {
				throw (Error) cause;
			}
			throw new IllegalStateException(operation + " failed", cause);
		}
	}

}

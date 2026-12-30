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

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import io.lettuce.core.TimeoutOptions.TimeoutSource;
import io.lettuce.core.protocol.RedisCommand;

/**
 * Internal Lettuce timeout source that skips Lettuce protocol timeout scheduling for
 * built-in synchronous and managed asynchronous dispatches (ER-533, ER-536). Synchronous
 * commands are bounded by the outer future timeout and built-in asynchronous commands by
 * easy-redis's own caller-side timeout wheel. Unmarked calls such as health, topology,
 * validation, pipeline, transaction and direct Lettuce asynchronous usage keep
 * protocol-level expiry. This class is transport implementation, not a supported
 * application extension point.
 *
 * @author Easy Redis contributors
 */
public final class SyncCommandTimeoutSource extends TimeoutSource {

	private static final ThreadLocal<Boolean> SYNCHRONOUS = new ThreadLocal<>();

	private static final ThreadLocal<Boolean> MANAGED_ASYNC = new ThreadLocal<>();

	private final long timeoutNanos;

	public SyncCommandTimeoutSource(Duration commandTimeout) {
		this.timeoutNanos = Objects.requireNonNull(commandTimeout, "commandTimeout").toNanos();
	}

	/**
	 * Mark the current thread while it is executing through a synchronous Lettuce facade.
	 * @return whether an outer synchronous command already owned the marker
	 */
	public static boolean enterSynchronous() {
		boolean previous = Boolean.TRUE.equals(SYNCHRONOUS.get());
		SYNCHRONOUS.set(Boolean.TRUE);
		return previous;
	}

	/**
	 * Restore the previous marker after a synchronous command, including failures.
	 * @param previous value returned by {@link #enterSynchronous() enterSynchronous}
	 */
	public static void exitSynchronous(boolean previous) {
		if (previous) {
			SYNCHRONOUS.set(Boolean.TRUE);
		}
		else {
			SYNCHRONOUS.remove();
		}
	}

	/**
	 * Mark the current thread while dispatching a built-in managed asynchronous command.
	 * Exit stores {@code false} instead of removing the thread-local entry so hot-path
	 * dispatches reuse one entry per thread.
	 * @return whether an outer managed asynchronous dispatch already owned the marker
	 */
	public static boolean enterManagedAsync() {
		boolean previous = Boolean.TRUE.equals(MANAGED_ASYNC.get());
		MANAGED_ASYNC.set(Boolean.TRUE);
		return previous;
	}

	/**
	 * Restore the previous managed asynchronous marker value after dispatch.
	 * @param previous value returned by {@link #enterManagedAsync() enterManagedAsync}
	 */
	public static void exitManagedAsync(boolean previous) {
		MANAGED_ASYNC.set(previous ? Boolean.TRUE : Boolean.FALSE);
	}

	@Override
	public long getTimeout(RedisCommand<?, ?, ?> command) {
		return (Boolean.TRUE.equals(SYNCHRONOUS.get()) || Boolean.TRUE.equals(MANAGED_ASYNC.get())) ? -1
				: this.timeoutNanos;
	}

	@Override
	public TimeUnit getTimeUnit() {
		return TimeUnit.NANOSECONDS;
	}

}

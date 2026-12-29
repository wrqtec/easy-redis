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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.netty.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Contract tests for the wheel-backed command timeout scheduler.
 *
 * @author Easy Redis contributors
 */
class CommandTimeoutEventExecutorGroupTests {

	private final CommandTimeoutEventExecutorGroup group = new CommandTimeoutEventExecutorGroup(1);

	@AfterEach
	void shutdown() {
		this.group.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
	}

	@Test
	void shortScheduledRunnableRetainsNettyTiming() throws Exception {
		CountDownLatch ran = new CountDownLatch(1);

		ScheduledFuture<?> future = this.group.schedule(ran::countDown, 1, TimeUnit.MILLISECONDS);

		assertThat(ran.await(1, TimeUnit.SECONDS)).isTrue();
		future.get(1, TimeUnit.SECONDS);
		assertThat(future.getClass().getSimpleName()).isNotEqualTo("WheelScheduledFuture");
		assertThat(future.isSuccess()).isTrue();
		assertThat(future.getDelay(TimeUnit.NANOSECONDS)).isNotPositive();
	}

	@Test
	void wheelRunnableRunsAndCompletes() throws Exception {
		CountDownLatch ran = new CountDownLatch(1);

		ScheduledFuture<?> future = this.group.schedule(ran::countDown, 1, TimeUnit.SECONDS);

		assertThat(future.getClass().getSimpleName()).isEqualTo("WheelScheduledFuture");
		assertThat(ran.await(2, TimeUnit.SECONDS)).isTrue();
		future.get(1, TimeUnit.SECONDS);
		assertThat(future.isSuccess()).isTrue();
	}

	@Test
	void cancellationPreventsExecution() throws Exception {
		CountDownLatch ran = new CountDownLatch(1);
		ScheduledFuture<?> future = this.group.schedule(ran::countDown, 1, TimeUnit.SECONDS);

		assertThat(future.cancel(false)).isTrue();

		assertThat(future.isCancelled()).isTrue();
		assertThat(ran.await(100, TimeUnit.MILLISECONDS)).isFalse();
		assertThat(future.cancel(false)).isFalse();
	}

	@Test
	void runningTaskCannotBeCancelled() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ScheduledFuture<?> future = this.group.schedule(() -> {
			started.countDown();
			try {
				if (!release.await(1, TimeUnit.SECONDS)) {
					throw new IllegalStateException("test task was not released");
				}
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
		}, 1, TimeUnit.SECONDS);

		assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
		try {
			assertThat(future.cancel(false)).isFalse();
		}
		finally {
			release.countDown();
		}
		future.get(1, TimeUnit.SECONDS);
		assertThat(future.isSuccess()).isTrue();
	}

	@Test
	void wheelRunnableRunsOnSelectedEventExecutor() throws Exception {
		AtomicReference<Thread> commandThread = new AtomicReference<>();
		ScheduledFuture<?> future = this.group.schedule(() -> commandThread.set(Thread.currentThread()), 1,
				TimeUnit.SECONDS);

		future.get(2, TimeUnit.SECONDS);

		assertThat(commandThread.get().getName()).startsWith("easy-redis-computation");
	}

	@Test
	void dispatchRejectionFailsFuture() {
		ScheduledFuture<?> future = this.group.schedule(() -> {
		}, 1, TimeUnit.SECONDS);
		this.group.next().shutdownGracefully(0, 1, TimeUnit.SECONDS);

		assertThatThrownBy(() -> future.get(3, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
			.hasCauseInstanceOf(RejectedExecutionException.class);
	}

	@Test
	void listenersRetainEventExecutorSemantics() throws Exception {
		CountDownLatch notified = new CountDownLatch(1);
		AtomicReference<Thread> listenerThread = new AtomicReference<>();
		ScheduledFuture<?> future = this.group.schedule(() -> {
		}, 1, TimeUnit.SECONDS);
		future.addListener(ignored -> {
			listenerThread.set(Thread.currentThread());
			notified.countDown();
		});

		assertThat(notified.await(2, TimeUnit.SECONDS)).isTrue();
		assertThat(listenerThread.get().getName()).startsWith("easy-redis-computation");
	}

	@Test
	void taskFailureIsPropagatedToTheFuture() {
		ScheduledFuture<?> future = this.group.schedule(() -> {
			throw new IllegalArgumentException("expected failure");
		}, 1, TimeUnit.SECONDS);

		assertThatThrownBy(future::get).isInstanceOf(ExecutionException.class)
			.hasCauseInstanceOf(IllegalArgumentException.class)
			.hasRootCauseMessage("expected failure");
	}

	@Test
	void shutdownCancelsPendingTasksAndRejectsNewSchedules() {
		ScheduledFuture<?> future = this.group.schedule(() -> {
		}, 1, TimeUnit.DAYS);

		this.group.shutdownGracefully(0, 1, TimeUnit.SECONDS);
		this.group.shutdownGracefully(0, 1, TimeUnit.SECONDS);

		assertThat(future.isCancelled()).isTrue();
		assertThatThrownBy(() -> this.group.schedule(() -> {
		}, 1, TimeUnit.MILLISECONDS)).isInstanceOf(RejectedExecutionException.class);
	}

	@Test
	void callerCancellationDoesNotDisturbLiveExpiries() throws Exception {
		int taskCount = 200;
		CountDownLatch liveTasks = new CountDownLatch(taskCount / 2);
		List<ScheduledFuture<?>> futures = new ArrayList<>(taskCount);
		for (int index = 0; index < taskCount; index++) {
			futures.add(this.group.schedule(liveTasks::countDown, 1, TimeUnit.SECONDS));
		}

		for (int index = 0; index < taskCount; index += 2) {
			assertThat(futures.get(index).cancel(false)).isTrue();
		}

		assertThat(liveTasks.await(3, TimeUnit.SECONDS)).isTrue();
		for (int index = 0; index < taskCount; index++) {
			ScheduledFuture<?> future = futures.get(index);
			if (index % 2 == 0) {
				assertThat(future.isCancelled()).isTrue();
			}
			else {
				future.get(1, TimeUnit.SECONDS);
				assertThat(future.isSuccess()).isTrue();
			}
		}
	}

	@Test
	void nullCommandsAreRejectedBeforeScheduling() {
		assertThatThrownBy(() -> this.group.schedule((Runnable) null, 1, TimeUnit.MILLISECONDS))
			.isInstanceOf(NullPointerException.class)
			.hasMessage("command");
	}

}

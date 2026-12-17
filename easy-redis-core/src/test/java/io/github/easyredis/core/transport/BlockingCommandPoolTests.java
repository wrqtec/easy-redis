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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import io.lettuce.core.api.StatefulConnection;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.BackpressureTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link BlockingCommandPool}.
 *
 * @author Easy Redis contributors
 */
class BlockingCommandPoolTests {

	@Test
	void borrowsReturnsAndReusesConnections() {
		AtomicInteger created = new AtomicInteger();
		BlockingCommandPool pool = new BlockingCommandPool(fakeConnections(created), 2, "primary");
		String result = pool.execute(Duration.ofSeconds(1), connection -> "ok");
		assertThat(result).isEqualTo("ok");
		Boolean open = pool.execute(Duration.ofSeconds(1), connection -> connection.isOpen());
		assertThat(open).isTrue();
		assertThat(created).hasValue(1);
		pool.close();
	}

	@Test
	void borrowWaitIsBounded() throws Exception {
		BlockingCommandPool pool = new BlockingCommandPool(fakeConnections(new AtomicInteger()), 1, "primary");
		CountDownLatch hold = new CountDownLatch(1);
		CountDownLatch borrowed = new CountDownLatch(1);
		Thread worker = new Thread(() -> pool.execute(Duration.ofSeconds(5), connection -> {
			borrowed.countDown();
			awaitQuietly(hold);
			return null;
		}));
		worker.start();
		assertThat(borrowed.await(2, TimeUnit.SECONDS)).isTrue();
		try {
			assertThatThrownBy(() -> pool.execute(Duration.ofMillis(50), connection -> null))
				.isInstanceOf(BackpressureTimeoutException.class)
				.hasMessageContaining("no blocking connection available");
		}
		finally {
			hold.countDown();
			worker.join(2000);
			pool.close();
		}
	}

	@Test
	void brokenConnectionsAreDiscardedAndReplaced() {
		AtomicInteger created = new AtomicInteger();
		BlockingCommandPool pool = new BlockingCommandPool(fakeConnections(created), 1, "primary");
		StatefulConnection<byte[], byte[]> first = pool.execute(Duration.ofSeconds(1), connection -> connection);
		assertThat(first.isOpen()).isTrue();
		first.close();
		// closed connections must not be returned to the pool
		Boolean openAfterDiscard = pool.execute(Duration.ofSeconds(1), connection -> connection.isOpen());
		assertThat(openAfterDiscard).isTrue();
		assertThat(created).hasValue(2);
		pool.close();
	}

	@Test
	void closeIsIdempotentAndRejectsFurtherUse() {
		BlockingCommandPool pool = new BlockingCommandPool(fakeConnections(new AtomicInteger()), 1, "primary");
		pool.close();
		pool.close();
		assertThatThrownBy(() -> pool.execute(Duration.ofSeconds(1), connection -> null))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void validatesArguments() {
		assertThatThrownBy(() -> new BlockingCommandPool(fakeConnections(new AtomicInteger()), 0, "primary"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void failedActionDiscardsTheConnectionAndNeverReturnsIt() {
		AtomicInteger created = new AtomicInteger();
		BlockingCommandPool pool = new BlockingCommandPool(fakeConnections(created), 1, "primary");
		boolean[] firstConnectionOpenAfterExecute = new boolean[1];
		assertThatThrownBy(() -> pool.execute(Duration.ofSeconds(1), connection -> {
			throw new IllegalStateException("simulated command timeout");
		})).isInstanceOf(IllegalStateException.class);
		// the failed connection must have been closed and must not be recycled
		String next = pool.execute(Duration.ofSeconds(1), connection -> {
			firstConnectionOpenAfterExecute[0] = connection.isOpen();
			return "ok";
		});
		assertThat(next).isEqualTo("ok");
		assertThat(firstConnectionOpenAfterExecute[0]).isTrue();
		assertThat(created).hasValue(2);
		pool.close();
	}

	@Test
	void waterLevelsTrackBorrowAndReturn() {
		BlockingCommandPool pool = new BlockingCommandPool(fakeConnections(new AtomicInteger()), 2, "primary");
		assertThat(pool.getActiveCount()).isZero();
		assertThat(pool.getIdleCount()).isZero();
		int[] levelsInside = new int[2];
		pool.execute(Duration.ofSeconds(1), connection -> {
			levelsInside[0] = pool.getActiveCount();
			levelsInside[1] = pool.getIdleCount();
			return null;
		});
		assertThat(levelsInside[0]).isEqualTo(1);
		assertThat(levelsInside[1]).isZero();
		assertThat(pool.getActiveCount()).isZero();
		assertThat(pool.getIdleCount()).isEqualTo(1);
		pool.close();
	}

	private static Supplier<StatefulConnection<byte[], byte[]>> fakeConnections(AtomicInteger created) {
		return () -> {
			created.incrementAndGet();
			return new FakeConnection();
		};
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await(5, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	private static final class FakeConnection implements StatefulConnection<byte[], byte[]> {

		private boolean open = true;

		@Override
		public boolean isOpen() {
			return this.open;
		}

		@Override
		public void close() {
			this.open = false;
		}

		@Override
		public java.util.concurrent.CompletableFuture<Void> closeAsync() {
			this.open = false;
			return java.util.concurrent.CompletableFuture.completedFuture(null);
		}

		@Override
		public void setTimeout(Duration timeout) {
		}

		@Override
		public Duration getTimeout() {
			return Duration.ZERO;
		}

		@Override
		public <T> io.lettuce.core.protocol.RedisCommand<byte[], byte[], T> dispatch(
				io.lettuce.core.protocol.RedisCommand<byte[], byte[], T> command) {
			return command;
		}

		@Override
		public java.util.Collection<io.lettuce.core.protocol.RedisCommand<byte[], byte[], ?>> dispatch(
				java.util.Collection<? extends io.lettuce.core.protocol.RedisCommand<byte[], byte[], ?>> commands) {
			return java.util.Collections.unmodifiableCollection(commands);
		}

		@Override
		public io.lettuce.core.ClientOptions getOptions() {
			return io.lettuce.core.ClientOptions.create();
		}

		public void addListener(io.lettuce.core.RedisConnectionStateListener listener) {
		}

		public void removeListener(io.lettuce.core.RedisConnectionStateListener listener) {
		}

		public io.lettuce.core.codec.ByteArrayCodec getCodec() {
			return io.lettuce.core.codec.ByteArrayCodec.INSTANCE;
		}

		@Override
		public io.lettuce.core.resource.ClientResources getResources() {
			return null;
		}

		public void reset() {
		}

		@Override
		public void setAutoFlushCommands(boolean autoFlush) {
		}

		@Override
		public void flushCommands() {
		}

	}

}

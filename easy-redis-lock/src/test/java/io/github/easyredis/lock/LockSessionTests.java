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
package io.github.easyredis.lock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LockSession} state transitions, reentrancy ordering, and
 * release-unknown reconciliation (ER-201).
 */
class LockSessionTests {

	private LockTestSupport.StubClient stubClient;

	private DefaultEasyRedisLock manager;

	@BeforeEach
	void setUp() {
		this.stubClient = new LockTestSupport.StubClient();
		this.manager = new DefaultEasyRedisLock(this.stubClient.client(), LockSettings.defaults(),
				LockEventListener.NOOP);
	}

	@AfterEach
	void tearDown() {
		this.manager.close();
	}

	private LockSession newSession(RecordingHandler handler) {
		LockSession session = new LockSession(this.manager, handler, "order:1", "token-1", false, true, 30_000,
				System::nanoTime);
		session.markAcquired(-1L, 1_700_000_000_000L);
		return session;
	}

	@Test
	void reentrantAcquiresShareOneSession() {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		LockHandle outer = session.innermostHandle();
		LockHandle inner = session.reenter();
		assertThat(session.getHoldCount()).isEqualTo(2);
		assertThat(outer.getFencingToken()).isEqualTo(inner.getFencingToken());
		assertThat(outer.getOwnerToken()).isEqualTo("token-1");
		inner.close();
		assertThat(session.getHoldCount()).isEqualTo(1);
		assertThat(session.getState()).isEqualTo(LockState.HELD);
		outer.close();
		assertThat(session.getState()).isEqualTo(LockState.RELEASED);
		assertThat(handler.releasedCounts).containsExactly(2, 1);
		assertThat(handler.finished).isEqualTo(1);
	}

	@Test
	void nestedHandlesMustCloseLifo() {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		LockHandle outer = session.innermostHandle();
		LockHandle inner = session.reenter();
		assertThatThrownBy(outer::close).isInstanceOf(LockUsageException.class).hasMessageContaining("LIFO");
		assertThat(session.getHoldCount()).isEqualTo(2);
		assertThat(session.getState()).isEqualTo(LockState.HELD);
		inner.close();
		outer.close();
		assertThat(session.getState()).isEqualTo(LockState.RELEASED);
	}

	@Test
	void doubleCloseIsLocallyIdempotent() {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		LockHandle handle = session.innermostHandle();
		handle.close();
		handle.close();
		assertThat(handler.releasedCounts).containsExactly(1);
		assertThat(session.getState()).isEqualTo(LockState.RELEASED);
	}

	@Test
	void closingHandleOfLostSessionReportsLockLost() {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		LockHandle handle = session.innermostHandle();
		session.transitionToLost(new IllegalStateException("lease expired"));
		assertThat(handle.getState()).isEqualTo(LockState.LOST);
		assertThatThrownBy(handle::close).isInstanceOf(LockLostException.class);
		assertThat(handler.releasedCounts).isEmpty();
		assertThat(handler.lostNotifications.get()).isEqualTo(1);
	}

	@Test
	void lostTransitionIsIdempotentAndNotifiesOnce() {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		session.transitionToLost(new IllegalStateException("first"));
		session.transitionToLost(new IllegalStateException("second"));
		assertThat(session.getState()).isEqualTo(LockState.LOST);
		assertThat(handler.lostNotifications.get()).isEqualTo(1);
	}

	@Test
	void releaseTimeoutMovesSessionToReleaseUnknown() {
		RecordingHandler handler = new RecordingHandler();
		handler.releaseFailure = new RuntimeException("simulated timeout");
		LockSession session = newSession(handler);
		LockHandle handle = session.innermostHandle();
		handle.close();
		assertThat(session.getState()).isEqualTo(LockState.RELEASE_UNKNOWN);
		assertThat(handler.releaseUnknownNotifications.get()).isEqualTo(1);
		// close while RELEASE_UNKNOWN is a local no-op; no replay against the server
		handle.close();
		assertThat(handler.releasedCounts).isEmpty();
		assertThat(session.getState()).isEqualTo(LockState.RELEASE_UNKNOWN);
	}

	@Test
	void decrementedReleaseKeepsUnknownUntilLeaseExpires() {
		RecordingHandler handler = new RecordingHandler();
		handler.releaseResult = LockScripts.RELEASED_STILL_HELD;
		LockSession session = newSession(handler);
		session.innermostHandle().close();
		assertThat(session.getState()).isEqualTo(LockState.RELEASE_UNKNOWN);
		assertThat(handler.releaseUnknownNotifications.get()).isEqualTo(1);
	}

	@Test
	void definitiveNotHeldOnReleaseCompletesAsReleasedAndAlarms() {
		RecordingHandler handler = new RecordingHandler();
		handler.releaseResult = LockScripts.RESULT_NOT_HELD;
		LockSession session = newSession(handler);
		session.innermostHandle().close();
		assertThat(session.getState()).isEqualTo(LockState.RELEASED);
		assertThat(handler.lostNotifications.get()).isEqualTo(1);
	}

	@Test
	void fixedLeaseExpiryIsDetectedAgainstMonotonicDeadline() {
		LockTestSupport.FakeTicker ticker = new LockTestSupport.FakeTicker();
		RecordingHandler handler = new RecordingHandler();
		LockSession session = new LockSession(this.manager, handler, "order:1", "token-1", false, false, 1_000,
				ticker::getAsLong);
		session.markAcquired(-1L, 1_700_000_000_000L);
		assertThat(session.isExpired(ticker.getAsLong())).isFalse();
		// simulated GC pause: 2 s of monotonic time pass without any activity
		ticker.advanceMillis(2_000);
		assertThat(session.isExpired(ticker.getAsLong())).isTrue();
		// watchdog-mode sessions never expire locally
		LockSession watched = new LockSession(this.manager, handler, "order:1", "token-1", false, true, 1_000,
				ticker::getAsLong);
		watched.markAcquired(-1L, 0L);
		assertThat(watched.isExpired(Long.MAX_VALUE)).isFalse();
	}

	@Test
	void reentryOnLostSessionFailsFast() {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		session.transitionToLost(null);
		assertThatThrownBy(session::reenter).isInstanceOf(LockLostException.class);
	}

	@Test
	void reentryRequiresOwningThread() throws Exception {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		AtomicReference<Throwable> failure = new AtomicReference<>();
		Thread other = new Thread(() -> {
			try {
				session.reenter();
			}
			catch (Throwable ex) {
				failure.set(ex);
			}
		});
		other.start();
		other.join();
		assertThat(failure.get()).isInstanceOf(LockUsageException.class);
	}

	@Test
	void rollbackHandleUndoesAFailedReentry() {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		DefaultLockHandle nested = session.reenter();
		session.rollbackHandle(nested);
		assertThat(session.getHoldCount()).isEqualTo(1);
		assertThat(session.getState()).isEqualTo(LockState.HELD);
	}

	@Test
	void closeHandleRejectsForeignHandle() {
		RecordingHandler handler = new RecordingHandler();
		LockSession session = newSession(handler);
		LockSession other = new LockSession(this.manager, handler, "order:2", "token-2", false, true, 30_000,
				System::nanoTime);
		other.markAcquired(-1L, 0L);
		DefaultLockHandle foreign = other.innermostHandle();
		assertThatThrownBy(() -> session.closeHandle(foreign)).isInstanceOf(LockUsageException.class);
	}

	/**
	 * Handler double recording release expectations and lifecycle notifications.
	 */
	static class RecordingHandler implements LockSession.Handler {

		final List<Integer> releasedCounts = new ArrayList<>();

		final AtomicInteger lostNotifications = new AtomicInteger();

		final AtomicInteger releaseUnknownNotifications = new AtomicInteger();

		volatile int finished;

		volatile int releaseResult = LockScripts.RELEASED_DELETED;

		volatile RuntimeException releaseFailure;

		volatile RuntimeException renewalFailure;

		@Override
		public void renew(LockSession session) {
			if (this.renewalFailure != null) {
				throw this.renewalFailure;
			}
		}

		@Override
		public int release(LockSession session, int expectedCount) {
			if (this.releaseFailure != null) {
				throw this.releaseFailure;
			}
			this.releasedCounts.add(expectedCount);
			return this.releaseResult;
		}

		@Override
		public void notifyLost(LockSession session, Throwable cause) {
			this.lostNotifications.incrementAndGet();
		}

		@Override
		public void notifyReleaseUnknown(LockSession session, Throwable cause) {
			this.releaseUnknownNotifications.incrementAndGet();
		}

		@Override
		public void sessionFinished(LockSession session) {
			this.finished++;
		}

	}

}

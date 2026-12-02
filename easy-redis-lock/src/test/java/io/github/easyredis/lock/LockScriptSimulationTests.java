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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Simulation tests of the lock script semantics against an in-memory Redis model
 * (ER-200): first-create fencing increment, reentry without re-increment, ownership and
 * expected-count checks, lease expiry, and cleanup conditions.
 */
class LockScriptSimulationTests {

	private static final String KEY = "order:{42}:lock";

	private static final String OWNER_A = "owner-a";

	private static final String OWNER_B = "owner-b";

	@Test
	void firstCreateIncrementsCounterAndStoresFence() {
		FakeLockRedis redis = new FakeLockRedis();
		String reply = redis.acquire(KEY, OWNER_A, 30_000, true);
		assertThat(reply).startsWith("1 1 ");
		assertThat(redis.counterValue(KEY)).isEqualTo(1L);
		assertThat(redis.counterIncrements()).isEqualTo(1);
		assertThat(redis.entry(KEY).fence).isEqualTo(1L);
		assertThat(redis.entry(KEY).count).isEqualTo(1);
	}

	@Test
	void reentryDoesNotIncrementCounterAndReturnsOriginalFence() {
		FakeLockRedis redis = new FakeLockRedis();
		redis.acquire(KEY, OWNER_A, 30_000, true);
		String reply = redis.acquire(KEY, OWNER_A, 30_000, true);
		assertThat(reply).startsWith("1 1 ");
		assertThat(redis.counterIncrements()).isEqualTo(1);
		assertThat(redis.entry(KEY).count).isEqualTo(2);
	}

	@Test
	void differentOwnerIsRejectedWhileHeld() {
		FakeLockRedis redis = new FakeLockRedis();
		redis.acquire(KEY, OWNER_A, 30_000, true);
		String reply = redis.acquire(KEY, OWNER_B, 30_000, true);
		assertThat(reply).startsWith("0 ");
		assertThat(redis.entry(KEY).owner).isEqualTo(OWNER_A);
		assertThat(redis.counterIncrements()).isEqualTo(1);
	}

	@Test
	void afterExpiryAnotherOwnerAcquiresAndCounterAdvances() {
		FakeLockRedis redis = new FakeLockRedis();
		redis.acquire(KEY, OWNER_A, 1_000, true);
		redis.advanceServerTime(2_000);
		String reply = redis.acquire(KEY, OWNER_B, 1_000, true);
		assertThat(reply).startsWith("1 2 ");
		assertThat(redis.entry(KEY).owner).isEqualTo(OWNER_B);
		assertThat(redis.entry(KEY).fence).isEqualTo(2L);
		// fencing tokens are strictly monotonic across owners of the same lock
	}

	@Test
	void renewExtendsLeaseOnlyForTheOwner() {
		FakeLockRedis redis = new FakeLockRedis();
		redis.acquire(KEY, OWNER_A, 1_000, false);
		assertThat(redis.renew(KEY, OWNER_B, 1_000)).startsWith("0 ");
		assertThat(redis.renew(KEY, OWNER_A, 5_000)).startsWith("1 ");
		redis.advanceServerTime(2_000);
		// the renewal protected the entry from expiring at the original deadline
		assertThat(redis.entry(KEY)).isNotNull();
		redis.advanceServerTime(4_000);
		assertThat(redis.entry(KEY)).isNull();
	}

	@Test
	void releaseRequiresOwnerAndExpectedCount() {
		FakeLockRedis redis = new FakeLockRedis();
		redis.acquire(KEY, OWNER_A, 30_000, false);
		redis.acquire(KEY, OWNER_A, 30_000, false);
		assertThat(redis.release(KEY, OWNER_B, 2)).startsWith("0 ");
		assertThat(redis.release(KEY, OWNER_A, 1)).startsWith("0 ");
		assertThat(redis.release(KEY, OWNER_A, 2)).startsWith("1 ");
		assertThat(redis.entry(KEY).count).isEqualTo(1);
		assertThat(redis.release(KEY, OWNER_A, 1)).startsWith("2 ");
		assertThat(redis.entry(KEY)).isNull();
	}

	@Test
	void cleanupDeletesOnlySameTokenCountOneEntries() {
		FakeLockRedis redis = new FakeLockRedis();
		redis.acquire(KEY, OWNER_A, 30_000, false);
		redis.acquire(KEY, OWNER_A, 30_000, false);
		// reentry count 2: cleanup must not touch the entry
		assertThat(redis.cleanup(KEY, OWNER_A)).startsWith("0 ");
		assertThat(redis.entry(KEY)).isNotNull();
		assertThat(redis.release(KEY, OWNER_A, 2)).startsWith("1 ");
		assertThat(redis.cleanup(KEY, OWNER_B)).startsWith("0 ");
		assertThat(redis.cleanup(KEY, OWNER_A)).startsWith("1 ");
		assertThat(redis.entry(KEY)).isNull();
	}

	@Test
	void fencingIsSkippedWhenDisabled() {
		FakeLockRedis redis = new FakeLockRedis();
		String reply = redis.acquire(KEY, OWNER_A, 30_000, false);
		assertThat(reply).startsWith("1  ");
		assertThat(redis.counterIncrements()).isZero();
		assertThat(redis.entry(KEY).fence).isEqualTo(-1L);
	}

	@Test
	void replyProtocolParsesBackToTheSameFields() {
		FakeLockRedis redis = new FakeLockRedis();
		LockScripts.Reply acquired = LockScripts.Reply.parse(redis.acquire(KEY, OWNER_A, 30_000, true));
		assertThat(acquired.getStatus()).isEqualTo(LockScripts.RESULT_ACQUIRED);
		assertThat(acquired.getFencingToken()).isEqualTo(1L);
		assertThat(acquired.getServerTimeMillis()).isEqualTo(redis.serverTimeMillis());
		LockScripts.Reply rejected = LockScripts.Reply.parse(redis.acquire(KEY, OWNER_B, 30_000, true));
		assertThat(rejected.getStatus()).isEqualTo(LockScripts.RESULT_NOT_HELD);
		assertThat(rejected.getFencingToken()).isEqualTo(LockScripts.NO_FENCING);
	}

}

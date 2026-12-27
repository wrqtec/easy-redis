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

import io.lettuce.core.cluster.SlotHash;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Same-slot assertions (ER-200): in cluster mode the lock hash and its fencing counter
 * must land in the same hash slot. The counter key is derived server-side from the
 * physical lock key by extracting the hash tag; these tests pin the derivation contract
 * using Lettuce's {@link SlotHash} without starting containers.
 */
class LockSlotTest {

	private static void assertSameSlot(String lockKey) {
		String fenceKey = FakeLockRedis.deriveFenceKey(lockKey);
		assertThat(SlotHash.getSlot(fenceKey)).as("lock key %s vs fence key %s", lockKey, fenceKey)
			.isEqualTo(SlotHash.getSlot(lockKey));
	}

	@Test
	void hashTaggedKeysShareTheSlotWithTheirCounter() {
		assertSameSlot("{order:42}:lock");
		assertSameSlot("erp:{tenant-7}:order:lock");
		assertSameSlot("{u}ser:100:lock");
	}

	@Test
	void untaggedKeysShareTheSlotWithTheirCounter() {
		// without a hash tag the whole key is the tag; the derivation wraps it in
		// braces, so both keys hash on the same CRC16 input
		assertSameSlot("order:42:lock");
		assertSameSlot("plain-lock");
		assertThat(FakeLockRedis.deriveFenceKey("order:42:lock")).isEqualTo("{order:42:lock}:easyredis:fence");
	}

	@Test
	void theLuaSourceDerivesTheCounterOnTheSameHashTag() {
		String source = LockScripts.ACQUIRE.getSource();
		assertThat(source).contains("easyredis:fence");
		assertThat(source).contains("INCR");
		assertThat(source).contains("PEXPIRE");
		assertThat(source).contains("HINCRBY");
	}

	@Test
	void counterIsIncrementedOnlyInsideTheAcquireScript() {
		assertThat(LockScripts.RENEW.getSource()).doesNotContain("INCR");
		assertThat(LockScripts.RELEASE.getSource()).doesNotContain("INCR");
		assertThat(LockScripts.CLEANUP.getSource()).doesNotContain("INCR");
	}

	@Test
	void scriptsAreRegisteredUnderStableNames() {
		assertThat(LockScripts.ACQUIRE.getName()).isEqualTo("easyredis.lock.acquire");
		assertThat(LockScripts.RENEW.getName()).isEqualTo("easyredis.lock.renew");
		assertThat(LockScripts.RELEASE.getName()).isEqualTo("easyredis.lock.release");
		assertThat(LockScripts.CLEANUP.getName()).isEqualTo("easyredis.lock.cleanup");
	}

}

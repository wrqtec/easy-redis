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
package io.github.easyredis.core.ops;

import java.util.Arrays;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

import io.lettuce.core.RedisCommandExecutionException;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.PartialMultiKeyException;
import io.github.easyredis.core.exception.PartialMultiKeyException.KeyOutcome;
import io.github.easyredis.core.ops.OpsTestSupport.Harness;
import io.github.easyredis.core.policy.TtlPolicy;

import static java.util.Collections.singletonMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for the explicit non-atomic cross-slot writes
 * ({@link StringOps#multiSetAcrossSlots(java.util.Map)},
 * {@link KeyOps#deleteAcrossSlots(java.util.Collection)} and their async variants):
 * per-slot grouping, partial failure reporting via {@link PartialMultiKeyException} and
 * the no-replay guarantee. The Redis side is faked with JDK proxies — no server needed.
 *
 * @author Easy Redis contributors
 */
class CrossSlotWriteTests {

	private static Harness failingHarness() {
		return new Harness((method, args) -> {
			switch (method) {
				case "del":
				case "exists":
				case "touch":
					failOnMarked((byte[][]) args[0]);
					return 1L;
				case "mset":
					failOnMarked(((java.util.Map<byte[], byte[]>) args[0]).keySet().toArray(new byte[0][]));
					return "OK";
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	private static void failOnMarked(byte[][] keys) {
		for (byte[] key : keys) {
			if (OpsTestSupport.string(key).contains("boom")) {
				throw new RedisCommandExecutionException("simulated group failure");
			}
		}
	}

	@Test
	void deleteAcrossSlotsSplitsPerSlotEvenUnderStrictPolicy() {
		Harness harness = failingHarness();
		LettuceKeyOps ops = harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());

		long deleted = ops.deleteAcrossSlots(Arrays.asList("{a}k1", "{b}k2", "{a}k3"));

		assertThat(deleted).isEqualTo(2); // two slot groups, faked DEL returns 1 each
		assertThat(harness.calls).containsExactly("del", "del");
	}

	@Test
	void deleteAcrossSlotsReportsPartialFailureWithPerKeyOutcomes() {
		Harness harness = failingHarness();
		LettuceKeyOps ops = harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());

		assertThatThrownBy(() -> ops.deleteAcrossSlots(Arrays.asList("{a}ok", "{b}boom", "{c}later")))
			.isInstanceOfSatisfying(PartialMultiKeyException.class, ex -> {
				assertThat(ex.getOutcomes().get("{a}ok")).isEqualTo(KeyOutcome.SUCCESS);
				assertThat(ex.getOutcomes().get("{b}boom")).isEqualTo(KeyOutcome.UNKNOWN);
				assertThat(ex.getOutcomes().get("{c}later")).isEqualTo(KeyOutcome.NOT_SENT);
			});
		// the NOT_SENT group was never dispatched — no whole-batch replay happened
		assertThat(harness.calls).containsExactly("del", "del");
	}

	@Test
	void multiSetAcrossSlotsSplitsPerSlot() {
		Harness harness = failingHarness();
		LettuceStringOps ops = harness.stringOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		java.util.Map<String, Object> values = new java.util.LinkedHashMap<>();
		values.put("{a}k1", "v1");
		values.put("{b}k2", "v2");
		values.put("{a}k3", "v3");

		ops.multiSetAcrossSlots(values);

		assertThat(harness.calls).containsExactly("mset", "mset");
		java.util.Map<byte[], byte[]> firstBatch = (java.util.Map<byte[], byte[]>) harness.callArgs.get(0)[0];
		assertThat(firstBatch.keySet().stream().map(OpsTestSupport::string)).containsExactly("app:{a}k1", "app:{a}k3");
	}

	@Test
	void multiSetAcrossSlotsNeverFallsBackToPlainMultiSet() {
		Harness harness = failingHarness();
		LettuceStringOps ops = harness.stringOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		java.util.Map<String, Object> values = new java.util.LinkedHashMap<>();
		values.put("{a}ok", "v1");
		values.put("{b}boom", "v2");

		assertThatThrownBy(() -> ops.multiSetAcrossSlots(values)).isInstanceOfSatisfying(PartialMultiKeyException.class,
				ex -> {
					assertThat(ex.getOutcomes().get("{a}ok")).isEqualTo(KeyOutcome.SUCCESS);
					assertThat(ex.getOutcomes().get("{b}boom")).isEqualTo(KeyOutcome.UNKNOWN);
				});
		assertThat(harness.calls).containsExactly("mset", "mset");
	}

	@Test
	void nonClusterDeleteAcrossSlotsIsASingleGroup() {
		Harness harness = failingHarness();
		LettuceKeyOps ops = harness.keyOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());

		long deleted = ops.deleteAcrossSlots(Arrays.asList("k1", "k2"));

		assertThat(deleted).isEqualTo(1L);
		assertThat(harness.calls).containsExactly("del");
		byte[][] keys = (byte[][]) harness.callArgs.get(0)[0];
		assertThat(keys.length).isEqualTo(2);
	}

	@Test
	void asyncDeleteAcrossSlotsSumsGroupsSequentially() throws Exception {
		Harness harness = failingHarness();
		LettuceAsyncKeyOps ops = harness.asyncKeyOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());

		Long deleted = ops.deleteAcrossSlots(Arrays.asList("{a}k1", "{b}k2")).get(5, TimeUnit.SECONDS);

		assertThat(deleted).isEqualTo(2);
		assertThat(harness.calls).containsExactly("del", "del");
	}

	@Test
	void asyncDeleteAcrossSlotsCompletesExceptionallyWithOutcomes() {
		Harness harness = failingHarness();
		LettuceAsyncKeyOps ops = harness.asyncKeyOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());

		assertThatThrownBy(() -> ops.deleteAcrossSlots(Arrays.asList("{a}ok", "{b}boom", "{c}later")).join())
			.isInstanceOf(CompletionException.class)
			.satisfies(ex -> {
				PartialMultiKeyException partial = (PartialMultiKeyException) ex.getCause();
				assertThat(partial.getOutcomes().get("{a}ok")).isEqualTo(KeyOutcome.SUCCESS);
				assertThat(partial.getOutcomes().get("{b}boom")).isEqualTo(KeyOutcome.UNKNOWN);
				assertThat(partial.getOutcomes().get("{c}later")).isEqualTo(KeyOutcome.NOT_SENT);
			});
		assertThat(harness.calls).containsExactly("del", "del");
	}

	@Test
	void asyncMultiSetAcrossSlotsCompletesAfterAllGroups() throws Exception {
		Harness harness = failingHarness();
		LettuceAsyncStringOps ops = harness.asyncStringOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());

		ops.multiSetAcrossSlots(singletonMap("{a}k1", "v1")).get(5, TimeUnit.SECONDS);

		assertThat(harness.calls).containsExactly("mset");
	}

	@Test
	void autoDeleteSplitFailureThrowsPartialMultiKey() {
		Harness harness = failingHarness();
		LettuceKeyOps ops = harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, TtlPolicy.defaults());

		assertThatThrownBy(() -> ops.delete("{a}ok", "{b}boom", "{c}later"))
			.isInstanceOfSatisfying(PartialMultiKeyException.class, ex -> {
				assertThat(ex.getOutcomes().get("{a}ok")).isEqualTo(KeyOutcome.SUCCESS);
				assertThat(ex.getOutcomes().get("{b}boom")).isEqualTo(KeyOutcome.UNKNOWN);
				assertThat(ex.getOutcomes().get("{c}later")).isEqualTo(KeyOutcome.NOT_SENT);
			});
		// the NOT_SENT group was never dispatched — no whole-batch replay happened
		assertThat(harness.calls).containsExactly("del", "del");
	}

	@Test
	void autoExistsSplitFailureThrowsPartialMultiKey() {
		Harness harness = failingHarness();
		LettuceKeyOps ops = harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, TtlPolicy.defaults());

		assertThatThrownBy(() -> ops.exists("{a}ok", "{b}boom", "{c}later"))
			.isInstanceOfSatisfying(PartialMultiKeyException.class, ex -> {
				assertThat(ex.getOutcomes().get("{a}ok")).isEqualTo(KeyOutcome.SUCCESS);
				assertThat(ex.getOutcomes().get("{b}boom")).isEqualTo(KeyOutcome.UNKNOWN);
				assertThat(ex.getOutcomes().get("{c}later")).isEqualTo(KeyOutcome.NOT_SENT);
			});
		assertThat(harness.calls).containsExactly("exists", "exists");
	}

	@Test
	void autoTouchSplitFailureThrowsPartialMultiKey() {
		Harness harness = failingHarness();
		LettuceKeyOps ops = harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, TtlPolicy.defaults());

		assertThatThrownBy(() -> ops.touch("{a}ok", "{b}boom", "{c}later"))
			.isInstanceOfSatisfying(PartialMultiKeyException.class, ex -> {
				assertThat(ex.getOutcomes().get("{a}ok")).isEqualTo(KeyOutcome.SUCCESS);
				assertThat(ex.getOutcomes().get("{b}boom")).isEqualTo(KeyOutcome.UNKNOWN);
				assertThat(ex.getOutcomes().get("{c}later")).isEqualTo(KeyOutcome.NOT_SENT);
			});
		assertThat(harness.calls).containsExactly("touch", "touch");
	}

	@Test
	void asyncAutoDeleteSplitFailureCompletesExceptionallyWithOutcomes() {
		Harness harness = failingHarness();
		LettuceAsyncKeyOps ops = harness.asyncKeyOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, TtlPolicy.defaults());

		assertThatThrownBy(() -> ops.delete("{a}ok", "{b}boom", "{c}later").join())
			.isInstanceOf(CompletionException.class)
			.satisfies(ex -> {
				PartialMultiKeyException partial = (PartialMultiKeyException) ex.getCause();
				assertThat(partial.getOutcomes().get("{a}ok")).isEqualTo(KeyOutcome.SUCCESS);
				assertThat(partial.getOutcomes().get("{b}boom")).isEqualTo(KeyOutcome.UNKNOWN);
				assertThat(partial.getOutcomes().get("{c}later")).isEqualTo(KeyOutcome.NOT_SENT);
			});
		assertThat(harness.calls).containsExactly("del", "del");
	}

}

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

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.exception.TtlRequiredException;
import io.github.easyredis.core.ops.OpsTestSupport.Harness;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.RequireTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;

import static io.github.easyredis.core.ops.OpsTestSupport.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettuceHyperLogLogOps}: key prefixing, require-ttl enforcement and
 * always same-slot multi-key operations (never auto-split, even under {@code AUTO}). The
 * Redis side is faked with JDK proxies — no server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceHyperLogLogOpsTests {

	private final Harness harness = new Harness((method, args) -> {
		switch (method) {
			case "pfadd":
				return 1L;
			case "pfcount":
				return 5L;
			case "pfmerge":
				return "OK";
			default:
				throw new UnsupportedOperationException(method);
		}
	});

	@Test
	void addAppliesKeyCodecPrefix() {
		LettuceHyperLogLogOps ops = this.harness.hyperLogLogOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		assertThat(ops.add("hll1", "user-1", "user-2")).isTrue();
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:hll1"));
		byte[][] elements = (byte[][]) args[1];
		assertThat(elements[0]).isEqualTo(bytes("S:user-1"));
		assertThat(elements[1]).isEqualTo(bytes("S:user-2"));
	}

	@Test
	void requireTtlRejectsAddAndMergeBeforeDispatch() {
		LettuceHyperLogLogOps ops = this.harness.hyperLogLogOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.of(RequireTtlMode.REJECT, ExistingTtlMode.PRESERVE));
		assertThatThrownBy(() -> ops.add("hll1", "user-1")).isInstanceOf(TtlRequiredException.class);
		assertThatThrownBy(() -> ops.merge("hll1", "hll2")).isInstanceOf(TtlRequiredException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void clusterStrictRejectsCrossSlotCount() {
		LettuceHyperLogLogOps ops = this.harness.hyperLogLogOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		assertThatThrownBy(() -> ops.count("{a}x", "{b}x")).isInstanceOf(CrossSlotException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void clusterAutoStillRejectsCrossSlotMerge() {
		LettuceHyperLogLogOps ops = this.harness.hyperLogLogOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO,
				TtlPolicy.defaults());
		assertThatThrownBy(() -> ops.merge("{a}x", "{b}x")).isInstanceOf(CrossSlotException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void countSendsAllKeysInOneCommand() {
		LettuceHyperLogLogOps ops = this.harness.hyperLogLogOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		assertThat(ops.count("hll1", "hll2")).isEqualTo(5L);
		assertThat(this.harness.calls).containsExactly("pfcount");
		byte[][] keys = (byte[][]) this.harness.callArgs.get(0)[0];
		assertThat(keys[0]).isEqualTo(bytes("app:hll1"));
		assertThat(keys[1]).isEqualTo(bytes("app:hll2"));
	}

	@Test
	void mergeEncodesDestinationAndSources() {
		LettuceHyperLogLogOps ops = this.harness.hyperLogLogOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		ops.merge("dest", "src1", "src2");
		assertThat(this.harness.calls).containsExactly("pfmerge");
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:dest"));
		byte[][] sources = (byte[][]) args[1];
		assertThat(sources[0]).isEqualTo(bytes("app:src1"));
		assertThat(sources[1]).isEqualTo(bytes("app:src2"));
	}

}

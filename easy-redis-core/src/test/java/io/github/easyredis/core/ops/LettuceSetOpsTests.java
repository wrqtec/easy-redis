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
import java.util.LinkedHashSet;
import java.util.Set;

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
 * Tests for {@link LettuceSetOps}: key prefixing, require-ttl enforcement, always
 * same-slot set algebra (never auto-split, even under {@code AUTO}) and result decoding.
 * The Redis side is faked with JDK proxies — no server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceSetOpsTests {

	private final Harness harness = new Harness((method, args) -> {
		switch (method) {
			case "sadd":
				return 1L;
			case "sismember":
				return true;
			case "smembers":
			case "sinter":
				return new LinkedHashSet<>(Arrays.asList(bytes("S:a"), bytes("S:b")));
			default:
				throw new UnsupportedOperationException(method);
		}
	});

	@Test
	void addAppliesKeyCodecPrefix() {
		LettuceSetOps ops = this.harness.setOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.add("set1", "a")).isEqualTo(1L);
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:set1"));
		byte[][] members = (byte[][]) args[1];
		assertThat(members[0]).isEqualTo(bytes("S:a"));
	}

	@Test
	void requireTtlRejectsAddBeforeDispatch() {
		LettuceSetOps ops = this.harness.setOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.of(RequireTtlMode.REJECT, ExistingTtlMode.PRESERVE));
		assertThatThrownBy(() -> ops.add("set1", "a")).isInstanceOf(TtlRequiredException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void clusterStrictRejectsCrossSlotIntersect() {
		LettuceSetOps ops = this.harness.setOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThatThrownBy(() -> ops.intersect("{a}x", Arrays.asList("{b}x"), String.class))
			.isInstanceOf(CrossSlotException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void clusterAutoStillRejectsCrossSlotUnion() {
		LettuceSetOps ops = this.harness.setOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, TtlPolicy.defaults());
		assertThatThrownBy(() -> ops.union("{a}x", Arrays.asList("{b}x"), String.class))
			.isInstanceOf(CrossSlotException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void membersDecodesToSet() {
		LettuceSetOps ops = this.harness.setOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		Set<String> members = ops.members("set1", String.class);
		assertThat(members).containsExactly("a", "b");
	}

	@Test
	void isMemberEncodesTheMember() {
		LettuceSetOps ops = this.harness.setOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.isMember("set1", "a")).isTrue();
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:set1"));
		assertThat(args[1]).isEqualTo(bytes("S:a"));
	}

}

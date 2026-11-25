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
import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.TtlRequiredException;
import io.github.easyredis.core.ops.OpsTestSupport.Harness;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.RequireTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;

import static io.github.easyredis.core.ops.OpsTestSupport.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettuceZSetOps}: key prefixing, require-ttl enforcement, score
 * pass-through and range-string forwarding. The Redis side is faked with JDK proxies — no
 * server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceZSetOpsTests {

	private final Harness harness = new Harness((method, args) -> {
		switch (method) {
			case "zadd":
				return 1L;
			case "zrangeWithScores":
				return Arrays.asList(io.lettuce.core.ScoredValue.just(1.5d, bytes("S:a")),
						io.lettuce.core.ScoredValue.just(2.5d, bytes("S:b")));
			case "zrangebyscore":
				return Arrays.asList(bytes("S:a"), bytes("S:b"));
			case "zcount":
				return 2L;
			default:
				throw new UnsupportedOperationException(method);
		}
	});

	@Test
	void addAppliesKeyCodecPrefixAndPassesScore() {
		LettuceZSetOps ops = this.harness.zsetOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.add("zset1", "member", 2.5d)).isTrue();
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:zset1"));
		assertThat(args[1]).isEqualTo(2.5d);
		assertThat(args[2]).isEqualTo(bytes("S:member"));
	}

	@Test
	void requireTtlRejectsAddBeforeDispatch() {
		LettuceZSetOps ops = this.harness.zsetOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.of(RequireTtlMode.REJECT, ExistingTtlMode.PRESERVE));
		assertThatThrownBy(() -> ops.add("zset1", "member", 1d)).isInstanceOf(TtlRequiredException.class);
		assertThatThrownBy(() -> ops.addAll("zset1", Arrays.asList(ScoredValue.of((Object) "member", 1d))))
			.isInstanceOf(TtlRequiredException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void addAllPreservesScoresInOrder() {
		LettuceZSetOps ops = this.harness.zsetOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		List<ScoredValue<Object>> members = Arrays.asList(ScoredValue.of((Object) "a", 1d),
				ScoredValue.of((Object) "b", 2d));
		assertThat(ops.addAll("zset1", members)).isEqualTo(1L);
		Object[] args = this.harness.callArgs.get(0);
		io.lettuce.core.ScoredValue<byte[]>[] sent = (io.lettuce.core.ScoredValue<byte[]>[]) args[1];
		assertThat(sent).hasSize(2);
		assertThat(sent[0].getScore()).isEqualTo(1d);
		assertThat(sent[0].getValue()).isEqualTo(bytes("S:a"));
		assertThat(sent[1].getScore()).isEqualTo(2d);
	}

	@Test
	void rangeWithScoresMapsScoresAndValues() {
		LettuceZSetOps ops = this.harness.zsetOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		List<ScoredValue<String>> values = ops.rangeWithScores("zset1", 0, -1, String.class);
		assertThat(values).hasSize(2);
		assertThat(values.get(0).getValue()).isEqualTo("a");
		assertThat(values.get(0).getScore()).isEqualTo(1.5d);
		assertThat(values.get(1).getValue()).isEqualTo("b");
		assertThat(values.get(1).getScore()).isEqualTo(2.5d);
	}

	@Test
	void rangeByScoreForwardsRedisRangeSyntaxUnchanged() {
		LettuceZSetOps ops = this.harness.zsetOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		List<String> values = ops.rangeByScore("zset1", "(1", "+inf", String.class);
		assertThat(values).containsExactly("a", "b");
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[1]).isEqualTo("(1");
		assertThat(args[2]).isEqualTo("+inf");
	}

	@Test
	void countForwardsRedisRangeSyntaxUnchanged() {
		LettuceZSetOps ops = this.harness.zsetOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.count("zset1", "-inf", "10")).isEqualTo(2L);
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[1]).isEqualTo("-inf");
		assertThat(args[2]).isEqualTo("10");
	}

}

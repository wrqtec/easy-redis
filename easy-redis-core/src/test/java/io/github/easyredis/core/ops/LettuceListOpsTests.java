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

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import io.lettuce.core.KeyValue;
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
 * Tests for {@link LettuceListOps}: key prefixing, require-ttl enforcement, blocking pops
 * running on the dedicated blocking pool and range decoding. The Redis side is faked with
 * JDK proxies — no server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceListOpsTests {

	private final Harness harness = new Harness((method, args) -> {
		switch (method) {
			case "lpush":
			case "rpush":
				return 2L;
			case "blpop":
			case "brpop":
				return KeyValue.just(bytes("app:list1"), bytes("S:item"));
			case "lrange":
				return Arrays.asList(bytes("S:a"), bytes("S:b"));
			default:
				throw new UnsupportedOperationException(method);
		}
	});

	@Test
	void leftPushAppliesKeyCodecPrefix() {
		LettuceListOps ops = this.harness.listOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.leftPush("list1", "a", "b")).isEqualTo(2L);
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:list1"));
		byte[][] values = (byte[][]) args[1];
		assertThat(values[0]).isEqualTo(bytes("S:a"));
		assertThat(values[1]).isEqualTo(bytes("S:b"));
	}

	@Test
	void requireTtlRejectsPushBeforeDispatch() {
		LettuceListOps ops = this.harness.listOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.of(RequireTtlMode.REJECT, ExistingTtlMode.PRESERVE));
		assertThatThrownBy(() -> ops.leftPush("list1", "a")).isInstanceOf(TtlRequiredException.class);
		assertThatThrownBy(() -> ops.rightPush("list1", "a")).isInstanceOf(TtlRequiredException.class);
		assertThat(this.harness.calls).isEmpty();
		assertThat(this.harness.blockingCalls).isEmpty();
	}

	@Test
	void blockingLeftPopRunsOnTheBlockingPool() {
		LettuceListOps ops = this.harness.listOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		String value = ops.blockingLeftPop("list1", Duration.ofSeconds(2), String.class);
		assertThat(value).isEqualTo("item");
		assertThat(this.harness.blockingCalls).containsExactly("blpop");
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void blockingRightPopRunsOnTheBlockingPool() {
		LettuceListOps ops = this.harness.listOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		String value = ops.blockingRightPop("list1", Duration.ofSeconds(2), String.class);
		assertThat(value).isEqualTo("item");
		assertThat(this.harness.blockingCalls).containsExactly("brpop");
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void rangeDecodesEveryElement() {
		LettuceListOps ops = this.harness.listOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		List<String> values = ops.range("list1", 0, -1, String.class);
		assertThat(values).containsExactly("a", "b");
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[1]).isEqualTo(0L);
		assertThat(args[2]).isEqualTo(-1L);
	}

}

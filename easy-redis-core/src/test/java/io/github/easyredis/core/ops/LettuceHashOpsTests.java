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
import java.util.Map;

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
 * Tests for {@link LettuceHashOps}: key prefixing, require-ttl enforcement, ordered
 * multi-get decoding and map assembly. The Redis side is faked with JDK proxies — no
 * server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceHashOpsTests {

	private final Harness harness = new Harness((method, args) -> {
		switch (method) {
			case "hget":
				return bytes("S:value1");
			case "hset":
				return true;
			case "hsetnx":
				return true;
			case "hmset":
				return "OK";
			case "hmget":
				return Arrays.asList(KeyValue.just(bytes("f1"), bytes("S:one")), KeyValue.empty(bytes("f2")),
						KeyValue.just(bytes("f3"), bytes("S:three")));
			case "hincrby":
				return 7L;
			default:
				throw new UnsupportedOperationException(method);
		}
	});

	@Test
	void getAppliesKeyCodecPrefixAndEncodesField() {
		LettuceHashOps ops = this.harness.hashOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.get("hash1", "f1", String.class)).isEqualTo("value1");
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:hash1"));
		assertThat(args[1]).isEqualTo(bytes("f1"));
	}

	@Test
	void requireTtlRejectsPlainPutBeforeDispatch() {
		LettuceHashOps ops = this.harness.hashOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.of(RequireTtlMode.REJECT, ExistingTtlMode.PRESERVE));
		assertThatThrownBy(() -> ops.put("hash1", "f1", "v")).isInstanceOf(TtlRequiredException.class);
		assertThatThrownBy(() -> ops.putAll("hash1", java.util.Collections.singletonMap("f1", "v")))
			.isInstanceOf(TtlRequiredException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void multiGetPreservesFieldOrderWithNullsForMissing() {
		LettuceHashOps ops = this.harness.hashOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		List<String> values = ops.multiGet("hash1", Arrays.asList("f1", "f2", "f3"), String.class);
		assertThat(values).containsExactly("one", null, "three");
	}

	@Test
	void putAllBuildsAnEncodedMap() {
		LettuceHashOps ops = this.harness.hashOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		Map<String, Object> fields = new java.util.LinkedHashMap<>();
		fields.put("a", "1");
		fields.put("b", "2");
		ops.putAll("hash1", fields);
		assertThat(this.harness.calls).containsExactly("hmset");
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:hash1"));
		@SuppressWarnings("unchecked")
		Map<byte[], byte[]> sent = (Map<byte[], byte[]>) args[1];
		assertThat(sent).hasSize(2);
		assertThat(sent.keySet().iterator().next()).isEqualTo(bytes("a"));
	}

	@Test
	void incrementPassesDeltaThrough() {
		LettuceHashOps ops = this.harness.hashOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.increment("hash1", "counter", 3L)).isEqualTo(7L);
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[2]).isEqualTo(3L);
	}

}

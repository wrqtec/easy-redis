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

import java.util.AbstractMap;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.lettuce.core.KeyValue;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.HotKeySettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.hotkey.HotKeyDetector;
import io.github.easyredis.core.exception.TtlRequiredException;
import io.github.easyredis.core.ops.OpsTestSupport.Harness;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.RequireTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;

import static io.github.easyredis.core.ops.OpsTestSupport.bytes;
import static io.github.easyredis.core.ops.OpsTestSupport.string;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettuceStringOps} (and one async smoke test): key prefixing,
 * require-ttl enforcement, cross-slot fail-fast and mget ordering. The Redis side is
 * faked with JDK proxies — no server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceStringOpsTests {

	private final Harness harness = new Harness((method, args) -> {
		switch (method) {
			case "get":
				return bytes("S:world");
			case "mget":
				return Arrays.asList(KeyValue.just(bytes("k1"), bytes("S:one")), KeyValue.empty(bytes("k2")),
						KeyValue.just(bytes("k3"), bytes("S:three")));
			case "set":
			case "mset":
				return "OK";
			default:
				throw new UnsupportedOperationException(method);
		}
	});

	@Test
	void getAppliesKeyCodecPrefix() {
		LettuceStringOps ops = this.harness.stringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		assertThat(ops.get("hello", String.class)).isEqualTo("world");
		assertThat(this.harness.calls).containsExactly("get");
		assertThat(this.harness.callArgs.get(0)[0]).isEqualTo(bytes("app:hello"));
	}

	@Test
	void requireTtlRejectsPlainSetBeforeDispatch() {
		LettuceStringOps ops = this.harness.stringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.of(RequireTtlMode.REJECT, ExistingTtlMode.PRESERVE));
		assertThatThrownBy(() -> ops.set("hello", "world")).isInstanceOf(TtlRequiredException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void clusterStrictRejectsCrossSlotMultiGet() {
		LettuceStringOps ops = this.harness.stringOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThatThrownBy(() -> ops.multiGet(Arrays.asList("{a}x", "{b}x"), String.class))
			.isInstanceOf(CrossSlotException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void multiGetPreservesOrderAndDecodesNulls() {
		LettuceStringOps ops = this.harness.stringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		List<String> values = ops.multiGet(Arrays.asList("one", "two", "three"), String.class);
		assertThat(values).containsExactly("one", null, "three");
		Object[] args = this.harness.callArgs.get(0);
		byte[][] keys = (byte[][]) args[0];
		assertThat(keys[0]).isEqualTo(bytes("app:one"));
		assertThat(keys[2]).isEqualTo(bytes("app:three"));
	}

	@Test
	void asyncGetResolvesThroughTheAsyncApi() {
		LettuceAsyncStringOps ops = this.harness.asyncStringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		assertThat(ops.get("hello", String.class).join()).isEqualTo("world");
		assertThat(this.harness.calls).containsExactly("get");
	}

	@Test
	void asyncSetCompletesWithVoidResult() {
		LettuceAsyncStringOps ops = this.harness.asyncStringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		assertThat(ops.set("hello", "world").join()).isNull();
		assertThat(this.harness.calls).containsExactly("set");
	}

	@Test
	void multiSetEncodesEveryEntry() {
		LettuceStringOps ops = this.harness.stringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		ops.multiSet(Collections.singletonMap("hello", "world"));
		assertThat(this.harness.calls).containsExactly("mset");
	}

	@Test
	void multiSetMergesDuplicateLogicalKeysLastWinsBeforeEncoding() {
		LettuceStringOps ops = this.harness.stringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		// a pathological map may surface the same logical key twice; the later
		// occurrence must win and produce a single encoded entry
		Map<String, String> duplicates = new AbstractMap<String, String>() {
			@Override
			public Set<Entry<String, String>> entrySet() {
				Set<Entry<String, String>> entries = new LinkedHashSet<>();
				entries.add(new AbstractMap.SimpleEntry<>("k", "first"));
				entries.add(new AbstractMap.SimpleEntry<>("k", "second"));
				return entries;
			}
		};

		ops.multiSet(duplicates);

		@SuppressWarnings("unchecked")
		Map<byte[], byte[]> batch = (Map<byte[], byte[]>) this.harness.callArgs.get(0)[0];
		assertThat(batch).hasSize(1);
		assertThat(batch.keySet().stream().map(OpsTestSupport::string)).containsExactly("app:k");
		assertThat(batch.values().stream().map(OpsTestSupport::string)).containsExactly("S:second");
	}

	@Test
	void syncAsyncAndMultiKeyPathsFeedTheSameBoundedDetector() {
		HotKeySettings settings = HotKeySettings.builder()
			.enabled(true)
			.sampleRate(1)
			.minSampleCount(1)
			.hmacSecret("0123456789abcdef-test-secret".toCharArray())
			.build();
		try (HotKeyDetector hotKeys = new HotKeyDetector(settings)) {
			Harness observed = new Harness((method, args) -> {
				if (method.equals("get")) {
					return bytes("S:world");
				}
				return Arrays.asList(KeyValue.just(bytes("k1"), bytes("S:one")),
						KeyValue.just(bytes("k2"), bytes("S:two")));
			}, hotKeys);
			LettuceStringOps sync = observed.stringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
					TtlPolicy.defaults());
			sync.get("hello", String.class);
			sync.multiGet(Arrays.asList("hello", "other"), String.class);
			observed.asyncStringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults())
				.get("hello", String.class)
				.join();

			assertThat(hotKeys.commandCount()).isEqualTo(4);
			assertThat(hotKeys.sampledCount()).isEqualTo(4);
			assertThat(hotKeys.snapshot().getTopKeys().get(0).getSampledCount()).isEqualTo(3);
		}
	}

}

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

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.ops.OpsTestSupport.Harness;
import io.github.easyredis.core.policy.TtlPolicy;

import static io.github.easyredis.core.ops.OpsTestSupport.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettuceKeyOps}: key prefixing, strict cross-slot fail-fast, AUTO
 * per-slot splitting of {@code DEL}/{@code EXISTS}/{@code TOUCH}, never-split
 * {@code RENAME} and ttl mapping. The Redis side is faked with JDK proxies — no server
 * needed.
 *
 * @author Easy Redis contributors
 */
class LettuceKeyOpsTests {

	private final Harness harness = new Harness((method, args) -> {
		switch (method) {
			case "del":
			case "touch":
				return 1L;
			case "exists":
				return 2L;
			case "expire":
				return true;
			case "pttl":
				return 1500L;
			case "persist":
				return true;
			case "type":
				return "string";
			case "rename":
				return "OK";
			default:
				throw new UnsupportedOperationException(method);
		}
	});

	@Test
	void deleteAppliesKeyCodecPrefix() {
		LettuceKeyOps ops = this.harness.keyOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.delete("k1")).isEqualTo(1L);
		byte[][] keys = (byte[][]) this.harness.callArgs.get(0)[0];
		assertThat(keys[0]).isEqualTo(bytes("app:k1"));
	}

	@Test
	void clusterStrictRejectsCrossSlotDelete() {
		LettuceKeyOps ops = this.harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThatThrownBy(() -> ops.delete("{a}x", "{b}x")).isInstanceOf(CrossSlotException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void clusterAutoSplitsDeletePerSlotAndSums() {
		LettuceKeyOps ops = this.harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, TtlPolicy.defaults());
		assertThat(ops.delete("{a}x", "{b}x")).isEqualTo(2L);
		assertThat(this.harness.calls).containsExactly("del", "del");
		for (Object[] args : this.harness.callArgs) {
			byte[][] group = (byte[][]) args[0];
			assertThat(group.length).isEqualTo(1);
		}
	}

	@Test
	void clusterAutoSplitsExistsPerSlotAndSums() {
		LettuceKeyOps ops = this.harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, TtlPolicy.defaults());
		assertThat(ops.exists("{a}x", "{b}x")).isEqualTo(4L);
		assertThat(this.harness.calls).containsExactly("exists", "exists");
	}

	@Test
	void clusterAutoStillRejectsCrossSlotRename() {
		LettuceKeyOps ops = this.harness.keyOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, TtlPolicy.defaults());
		assertThatThrownBy(() -> ops.rename("{a}x", "{b}x")).isInstanceOf(CrossSlotException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void asyncClusterAutoSplitsDeletePerSlotAndSums() {
		LettuceAsyncKeyOps ops = this.harness.asyncKeyOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO,
				TtlPolicy.defaults());
		assertThat(ops.delete("{a}x", "{b}x").join()).isEqualTo(2L);
		assertThat(this.harness.calls).containsExactly("del", "del");
	}

	@Test
	void expireRoundsSubSecondTtlsUpToWholeSeconds() {
		LettuceKeyOps ops = this.harness.keyOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.expire("k1", Duration.ofMillis(1500))).isTrue();
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:k1"));
		assertThat(args[1]).isEqualTo(2L);
	}

	@Test
	void timeToLiveMapsPositivePttlToExpiringKeyTtl() {
		LettuceKeyOps ops = this.harness.keyOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.timeToLive("k1")).isEqualTo(KeyTtl.expiring(Duration.ofMillis(1500)));
	}

	@Test
	void timeToLiveDistinguishesPersistentFromMissing() {
		Harness persistent = new Harness((method, args) -> -1L);
		LettuceKeyOps persistentOps = persistent.keyOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.defaults());
		assertThat(persistentOps.timeToLive("k1")).isEqualTo(KeyTtl.persistent());

		Harness missing = new Harness((method, args) -> -2L);
		LettuceKeyOps missingOps = missing.keyOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(missingOps.timeToLive("k1")).isEqualTo(KeyTtl.missing());
	}

}

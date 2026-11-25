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
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.key.KeyMasker;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.observability.SlowCommandEvent;
import io.github.easyredis.core.observability.SlowCommandLogger;
import io.github.easyredis.core.ops.OpsTestSupport.CommandHandler;
import io.github.easyredis.core.ops.OpsTestSupport.Harness;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.script.LuaScript;
import io.github.easyredis.core.script.ScriptManager;

import static io.github.easyredis.core.ops.OpsTestSupport.bytes;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for slow-command-log detail propagation (M6): covered key-based and script paths
 * pass a {@link KeyMasker} fingerprint into the slow event detail, never the raw key or
 * script name, and uncovered paths pass {@code null}. A near-zero threshold makes every
 * recorded command "slow" so the listener sees each event.
 *
 * @author Easy Redis contributors
 */
class LettuceSlowLogDetailTests {

	private static final LuaScript INCR_SCRIPT = LuaScript.of("incr-by",
			"local v = redis.call('GET', KEYS[1]) or 0; return redis.call('SET', KEYS[1], v + ARGV[1])");

	private SlowCommandLogger logger;

	@AfterEach
	void tearDown() {
		if (this.logger != null) {
			this.logger.close();
		}
	}

	private Harness harness(CommandHandler handler, List<SlowCommandEvent> events, CountDownLatch delivered) {
		this.logger = new SlowCommandLogger(SlowLogSettings.builder().threshold(Duration.ofNanos(1)).build(), "test",
				(event) -> {
					events.add(event);
					delivered.countDown();
				});
		return new Harness(handler, EasyRedisMetrics.noop(), this.logger);
	}

	@Test
	void stringGetCarriesMaskedKeyDetailWithoutRawKey() throws Exception {
		List<SlowCommandEvent> events = new CopyOnWriteArrayList<>();
		CountDownLatch delivered = new CountDownLatch(1);
		Harness harness = harness((method, args) -> {
			if (method.equals("get")) {
				return bytes("S:v");
			}
			throw new UnsupportedOperationException(method);
		}, events, delivered);

		harness.stringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults())
			.get("user:42", String.class);

		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(events).hasSize(1);
		SlowCommandEvent event = events.get(0);
		assertThat(event.getCommand()).isEqualTo("string.get");
		assertThat(event.getMaskedKeyPattern()).isEqualTo(KeyMasker.fingerprint("hash", "user:42"));
		assertThat(event.getMaskedKeyPattern()).startsWith("hash:").doesNotContain("user").doesNotContain("42");
	}

	@Test
	void keyDeleteCarriesMaskedKeyDetail() throws Exception {
		List<SlowCommandEvent> events = new CopyOnWriteArrayList<>();
		CountDownLatch delivered = new CountDownLatch(1);
		Harness harness = harness((method, args) -> {
			if (method.equals("del")) {
				return 1L;
			}
			throw new UnsupportedOperationException(method);
		}, events, delivered);

		harness.keyOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults()).delete("session:9");

		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(events).hasSize(1);
		SlowCommandEvent event = events.get(0);
		assertThat(event.getCommand()).isEqualTo("key.delete");
		assertThat(event.getMaskedKeyPattern()).isEqualTo(KeyMasker.fingerprint("hash", "session:9"));
	}

	@Test
	void scriptExecuteCarriesScriptNameHashWithoutScriptName() throws Exception {
		List<SlowCommandEvent> events = new CopyOnWriteArrayList<>();
		CountDownLatch delivered = new CountDownLatch(1);
		Harness harness = harness((method, args) -> {
			switch (method) {
				case "evalsha":
					return bytes("S:done");
				case "scriptLoad":
					return INCR_SCRIPT.getSha1();
				default:
					throw new UnsupportedOperationException(method);
			}
		}, events, delivered);
		ScriptManager scripts = new ScriptManager("test");
		LettuceScriptOps ops = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts, false);
		ops.register(INCR_SCRIPT);

		String result = ops.execute("incr-by", Collections.singletonList("counter"), Collections.emptyList(),
				String.class);

		assertThat(result).isEqualTo("done");
		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(events).hasSize(1);
		SlowCommandEvent event = events.get(0);
		assertThat(event.getCommand()).isEqualTo("script:evalsha");
		assertThat(event.getMaskedKeyPattern()).isEqualTo(KeyMasker.fingerprint("script", "incr-by"));
		assertThat(event.getMaskedKeyPattern()).startsWith("script:").doesNotContain("incr-by");
	}

	@Test
	void uncoveredPathsPassNullDetail() throws Exception {
		List<SlowCommandEvent> events = new CopyOnWriteArrayList<>();
		CountDownLatch delivered = new CountDownLatch(1);
		Harness harness = harness((method, args) -> {
			if (method.equals("mget")) {
				return Collections.emptyList();
			}
			throw new UnsupportedOperationException(method);
		}, events, delivered);

		harness.stringOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults())
			.multiGet(Arrays.asList("a", "b"), String.class);

		assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(events).hasSize(1);
		assertThat(events.get(0).getCommand()).isEqualTo("string.multiGet");
		assertThat(events.get(0).getMaskedKeyPattern()).isNull();
	}

}

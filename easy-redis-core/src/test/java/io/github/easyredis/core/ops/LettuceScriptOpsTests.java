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
import java.util.concurrent.atomic.AtomicInteger;

import io.lettuce.core.RedisNoScriptException;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.exception.ArbitraryEvalDisabledException;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.exception.ScriptNotRegisteredException;
import io.github.easyredis.core.metrics.CommandOutcome;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.observability.SlowCommandEvent;
import io.github.easyredis.core.observability.SlowCommandLogger;
import io.github.easyredis.core.ops.OpsTestSupport.Harness;
import io.github.easyredis.core.script.LuaScript;
import io.github.easyredis.core.script.ScriptManager;

import static io.github.easyredis.core.ops.OpsTestSupport.bytes;
import static io.github.easyredis.core.ops.OpsTestSupport.string;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettuceScriptOps}: registered-script-only execution, EVALSHA with
 * node-local NOSCRIPT recovery, same-slot enforcement and the arbitrary-EVAL gate. The
 * Redis side is faked with JDK proxies — no server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceScriptOpsTests {

	private static final LuaScript INCR_SCRIPT = LuaScript.of("incr-by",
			"local v = redis.call('GET', KEYS[1]) or 0; return redis.call('SET', KEYS[1], v + ARGV[1])");

	private static Harness harness() {
		return new Harness((method, args) -> {
			switch (method) {
				case "evalsha":
					return bytes("S:done");
				case "scriptLoad":
					return INCR_SCRIPT.getSha1();
				case "eval":
					return bytes("S:eval-result");
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	@Test
	void registeredScriptExecutesViaEvalshaWithPrefixedKeys() {
		Harness harness = harness();
		ScriptManager scripts = new ScriptManager("test");
		LettuceScriptOps ops = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts, false);
		ops.register(INCR_SCRIPT);

		String result = ops.execute("incr-by", Arrays.asList("counter"), Arrays.<Object>asList(2), String.class);

		assertThat(result).isEqualTo("done");
		assertThat(harness.calls).containsExactly("evalsha");
		assertThat(harness.callArgs.get(0)[0]).isEqualTo(INCR_SCRIPT.getSha1());
		byte[][] keys = (byte[][]) harness.callArgs.get(0)[2];
		assertThat(string(keys[0])).isEqualTo("app:counter");
		byte[][] arguments = (byte[][]) harness.callArgs.get(0)[3];
		assertThat(string(arguments[0])).isEqualTo("S:2");
	}

	@Test
	void rawScriptArgumentsBypassTheBusinessSerializer() {
		Harness harness = harness();
		ScriptManager scripts = new ScriptManager("test");
		LettuceScriptOps ops = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts, false);
		ops.register(INCR_SCRIPT);
		byte[] binary = new byte[] { 0, 1, 2 };

		byte[] result = ops.executeRaw("incr-by", Collections.singletonList("counter"),
				Arrays.asList("raw", 2L, true, 'x', binary));

		assertThat(result).isEqualTo(bytes("S:done"));
		byte[][] arguments = (byte[][]) harness.callArgs.get(0)[3];
		assertThat(string(arguments[0])).isEqualTo("raw");
		assertThat(string(arguments[1])).isEqualTo("2");
		assertThat(string(arguments[2])).isEqualTo("true");
		assertThat(string(arguments[3])).isEqualTo("x");
		assertThat(arguments[4]).containsExactly(0, 1, 2).isNotSameAs(binary);
	}

	@Test
	void rawScriptRejectsStructuredAndNullArgumentsBeforeDispatch() {
		Harness harness = harness();
		ScriptManager scripts = new ScriptManager("test");
		scripts.register(INCR_SCRIPT);
		LettuceScriptOps ops = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts, false);

		assertThatThrownBy(() -> ops.executeRaw("incr-by", Collections.singletonList("counter"),
				Collections.singletonList(new Object())))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("argument 0");
		assertThatThrownBy(
				() -> ops.executeRaw("incr-by", Collections.singletonList("counter"), Collections.singletonList(null)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(harness.calls).isEmpty();
	}

	@Test
	void noscriptReplyLoadsTheScriptAndRetriesOnceOnTheSameConnection() {
		AtomicInteger evalshaCalls = new AtomicInteger();
		Harness harness = new Harness((method, args) -> {
			if (method.equals("evalsha") && evalshaCalls.incrementAndGet() == 1) {
				throw new RedisNoScriptException("NOSCRIPT No matching script");
			}
			if (method.equals("evalsha")) {
				return bytes("S:done");
			}
			if (method.equals("scriptLoad")) {
				return INCR_SCRIPT.getSha1();
			}
			throw new UnsupportedOperationException(method);
		});
		ScriptManager scripts = new ScriptManager("test");
		scripts.register(INCR_SCRIPT);
		LettuceScriptOps ops = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts, false);

		String result = ops.execute("incr-by", Collections.singletonList("counter"), Collections.emptyList(),
				String.class);

		assertThat(result).isEqualTo("done");
		assertThat(harness.calls).containsExactly("evalsha", "scriptLoad", "evalsha");
		assertThat(evalshaCalls).hasValue(2);
	}

	@Test
	void unregisteredScriptFailsFastWithoutDispatch() {
		Harness harness = harness();
		LettuceScriptOps ops = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				new ScriptManager("test"), false);

		assertThatThrownBy(() -> ops.executeRaw("missing", Collections.emptyList(), Collections.emptyList()))
			.isInstanceOf(ScriptNotRegisteredException.class);
		assertThat(harness.calls).isEmpty();
	}

	@Test
	void clusterScriptsRequireSameSlotKeysEvenUnderAutoPolicy() {
		Harness harness = harness();
		ScriptManager scripts = new ScriptManager("test");
		scripts.register(INCR_SCRIPT);
		LettuceScriptOps ops = harness.scriptOps(RedisMode.CLUSTER, CrossSlotPolicy.AUTO, scripts, false);

		assertThatThrownBy(() -> ops.executeRaw("incr-by", Arrays.asList("{a}x", "{b}y"), Collections.emptyList()))
			.isInstanceOf(CrossSlotException.class);
		assertThat(harness.calls).isEmpty();
	}

	@Test
	void arbitraryEvalIsRejectedUnlessExplicitlyEnabled() {
		Harness harness = harness();
		ScriptManager scripts = new ScriptManager("test");
		LettuceScriptOps ops = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts, false);

		assertThatThrownBy(() -> ops.eval("return 1", Collections.emptyList(), Collections.emptyList(), String.class))
			.isInstanceOf(ArbitraryEvalDisabledException.class);
		assertThat(harness.calls).isEmpty();

		LettuceScriptOps enabledOps = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts, true);
		assertThat(enabledOps.eval("return 1", Collections.emptyList(), Collections.emptyList(), String.class))
			.isEqualTo("eval-result");
		assertThat(harness.calls).containsExactly("eval");
	}

	@Test
	void asyncExecuteMirrorsTheRegisteredOnlyContract() throws Exception {
		Harness harness = harness();
		ScriptManager scripts = new ScriptManager("test");
		LettuceAsyncScriptOps ops = harness.asyncScriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts,
				false);
		scripts.register(INCR_SCRIPT);

		String result = ops
			.execute("incr-by", Collections.singletonList("counter"), Collections.emptyList(), String.class)
			.get();

		assertThat(result).isEqualTo("done");
		assertThat(harness.calls).containsExactly("evalsha");
	}

	@Test
	void asyncRawScriptArgumentsBypassTheBusinessSerializer() throws Exception {
		Harness harness = harness();
		ScriptManager scripts = new ScriptManager("test");
		LettuceAsyncScriptOps ops = harness.asyncScriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts,
				false);
		scripts.register(INCR_SCRIPT);

		byte[] result = ops.executeRaw("incr-by", Collections.singletonList("counter"), Arrays.asList("raw", 2L))
			.get(5, TimeUnit.SECONDS);

		assertThat(result).isEqualTo(bytes("S:done"));
		byte[][] arguments = (byte[][]) harness.callArgs.get(0)[3];
		assertThat(string(arguments[0])).isEqualTo("raw");
		assertThat(string(arguments[1])).isEqualTo("2");
	}

	@Test
	void scriptNameNeverReachesMetricsOrSlowLogLabels() throws Exception {
		RecordingMetrics metrics = new RecordingMetrics();
		CountDownLatch delivered = new CountDownLatch(1);
		List<SlowCommandEvent> events = new CopyOnWriteArrayList<>();
		SlowCommandLogger slowLog = new SlowCommandLogger(
				SlowLogSettings.builder().threshold(Duration.ofNanos(1)).minIntervalPerCommand(Duration.ZERO).build(),
				"test", event -> {
					events.add(event);
					delivered.countDown();
				});
		try {
			Harness harness = new Harness((method, args) -> {
				switch (method) {
					case "evalsha":
						return bytes("S:done");
					case "scriptLoad":
						return INCR_SCRIPT.getSha1();
					default:
						throw new UnsupportedOperationException(method);
				}
			}, metrics, slowLog);
			String userControlledName = "user-controlled-script-name-9f8e7d6c";
			ScriptManager scripts = new ScriptManager("test");
			scripts.register(LuaScript.of(userControlledName, "return 1"));
			LettuceScriptOps ops = harness.scriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts, false);

			String result = ops.execute(userControlledName, Collections.emptyList(), Collections.emptyList(),
					String.class);

			assertThat(result).isEqualTo("done");
			assertThat(metrics.commands).containsExactly("script:evalsha");
			assertThat(metrics.slowCommands).containsExactly("script:evalsha");
			assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(events).hasSize(1);
			assertThat(events.get(0).getCommand()).isEqualTo("script:evalsha");
		}
		finally {
			slowLog.close();
		}
	}

	@Test
	void asyncScriptNameNeverReachesMetricsLabels() throws Exception {
		RecordingMetrics metrics = new RecordingMetrics();
		Harness harness = new Harness((method, args) -> {
			switch (method) {
				case "evalsha":
					return bytes("S:done");
				case "scriptLoad":
					return INCR_SCRIPT.getSha1();
				default:
					throw new UnsupportedOperationException(method);
			}
		}, metrics, null);
		String userControlledName = "another-user-controlled-name-1234567890";
		ScriptManager scripts = new ScriptManager("test");
		scripts.register(LuaScript.of(userControlledName, "return 1"));
		LettuceAsyncScriptOps ops = harness.asyncScriptOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, scripts,
				false);

		String result = ops.execute(userControlledName, Collections.emptyList(), Collections.emptyList(), String.class)
			.get(5, TimeUnit.SECONDS);

		assertThat(result).isEqualTo("done");
		assertThat(metrics.commands).containsExactly("script:evalsha");
	}

	/**
	 * Records every command label the executor reports.
	 */
	private static final class RecordingMetrics implements EasyRedisMetrics {

		final List<String> commands = new CopyOnWriteArrayList<>();

		final List<String> slowCommands = new CopyOnWriteArrayList<>();

		@Override
		public void recordCommand(String command, CommandOutcome outcome, Duration elapsed) {
			this.commands.add(command);
		}

		@Override
		public void recordSlowCommand(String command) {
			this.slowCommands.add(command);
		}

	}

}

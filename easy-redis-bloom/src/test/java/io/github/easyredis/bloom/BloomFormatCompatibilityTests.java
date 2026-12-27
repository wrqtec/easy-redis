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
package io.github.easyredis.bloom;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.ScriptOps;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkToken;
import io.github.easyredis.core.script.LuaScript;

import static org.assertj.core.api.Assertions.assertThat;

class BloomFormatCompatibilityTests {

	private final Properties fixture = new Properties();

	@BeforeEach
	void loadCheckedInFixture() throws IOException {
		try (InputStream input = getClass().getResourceAsStream("/compatibility/bloom-format-v1.properties")) {
			assertThat(input).as("checked-in Bloom v1 fixture").isNotNull();
			this.fixture.load(input);
		}
		assertThat(this.fixture.getProperty("format.version")).isEqualTo("1");
	}

	@Test
	void pinsV1KeysMetadataArgumentsAndHashVector() throws Exception {
		RecordingScriptOps scripts = new RecordingScriptOps(this.fixture);
		EasyRedisClient client = client(scripts);
		BloomFilterSettings settings = BloomFilterSettings.of(longValue("settings.expectedInsertions"),
				Double.parseDouble(value("settings.falsePositiveProbability")), longValue("settings.generation"));
		try (BloomFilter filter = BloomFilters.open(client, value("filter.name"), settings)) {
			ScriptCall ensure = scripts.only(BloomScripts.ENSURE_SCRIPT);
			assertThat(ensure.keys).containsExactlyElementsOf(csv("keys"));
			assertThat(wireValues(ensure.arguments)).isEqualTo(value("ensure.argv"));
			assertThat(hashFields(scripts.registered(BloomScripts.ENSURE_SCRIPT)))
				.containsExactlyElementsOf(csv("metadata.fields"));

			BloomFilterMetadata metadata = filter.getMetadata();
			assertThat(metadata.getExpectedInsertions()).isEqualTo(longValue("settings.expectedInsertions"));
			assertThat(metadata.getFalsePositiveProbability())
				.isEqualTo(Double.parseDouble(value("settings.falsePositiveProbability")));
			assertThat(metadata.getNumBits()).isEqualTo(longValue("metadata.numBits"));
			assertThat(metadata.getNumHashFunctions()).isEqualTo(intValue("metadata.numHashFunctions"));
			assertThat(metadata.getGeneration()).isEqualTo(longValue("settings.generation"));
			assertThat(metadata.getHashAlgorithm()).isEqualTo(value("metadata.hashAlgorithm"));
			assertThat(metadata.getHashVersion()).isEqualTo(longValue("metadata.hashVersion"));

			byte[] input = value("hash.input").getBytes(StandardCharsets.UTF_8);
			byte[] digest = MessageDigest.getInstance(metadata.getHashAlgorithm()).digest(input);
			assertThat(hex(digest)).isEqualTo(value("hash.sha256"));
			BloomFilterAddResult result = filter.add(value("hash.input"));
			assertThat(result.isBitsChanged()).isTrue();
			assertThat(result.getEstimatedInsertions()).isOne();
			ScriptCall add = scripts.only(BloomScripts.ADD_SCRIPT);
			assertThat(add.keys).containsExactlyElementsOf(csv("keys"));
			assertThat(wireValues(add.arguments)).isEqualTo(value("add.argv"));
			assertThat(add.arguments.subList(5, add.arguments.size())).containsExactlyElementsOf(
					csv("hash.offsets").stream().map(Long::valueOf).collect(Collectors.toList()));
		}
	}

	private String value(String key) {
		String value = this.fixture.getProperty(key);
		assertThat(value).as("fixture property %s", key).isNotNull();
		return value;
	}

	private long longValue(String key) {
		return Long.parseLong(value(key));
	}

	private int intValue(String key) {
		return Integer.parseInt(value(key));
	}

	private List<String> csv(String key) {
		return Arrays.asList(value(key).split(",", -1));
	}

	private static String wireValues(List<Object> arguments) {
		return arguments.stream().map(String::valueOf).collect(Collectors.joining(","));
	}

	private static List<String> hashFields(LuaScript script) {
		String prefix = "redis.call('HSET', KEYS[1], ";
		String source = script.getSource();
		assertThat(source).contains(prefix);
		int start = source.indexOf(prefix) + prefix.length();
		String[] tokens = source.substring(start, source.indexOf(')', start)).split(", ");
		List<String> fields = new ArrayList<>();
		for (int index = 0; index < tokens.length; index += 2) {
			String token = tokens[index];
			fields.add(token.substring(1, token.length() - 1));
		}
		return fields;
	}

	private static String hex(byte[] bytes) {
		StringBuilder result = new StringBuilder(bytes.length * 2);
		for (byte value : bytes) {
			result.append(Character.forDigit((value >> 4) & 0xF, 16));
			result.append(Character.forDigit(value & 0xF, 16));
		}
		return result.toString();
	}

	private static EasyRedisClient client(ScriptOps scripts) {
		EasyRedisWorkScope scope = new DirectScope();
		return proxy(EasyRedisClient.class, (instance, method, arguments) -> {
			switch (method.getName()) {
				case "script":
					return scripts;
				case "openScope":
					return scope;
				case "getInstanceName":
					return "golden";
				case "close":
					return null;
				case "hashCode":
					return System.identityHashCode(instance);
				case "equals":
					return instance == arguments[0];
				case "toString":
					return "GoldenBloomClient";
				default:
					throw new UnsupportedOperationException(method.getName());
			}
		});
	}

	@SuppressWarnings("unchecked")
	private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler);
	}

	private static final class ScriptCall {

		private final String name;

		private final List<String> keys;

		private final List<Object> arguments;

		private ScriptCall(String name, List<String> keys, List<Object> arguments) {
			this.name = name;
			this.keys = new ArrayList<>(keys);
			this.arguments = new ArrayList<>(arguments);
		}

	}

	private static final class RecordingScriptOps implements ScriptOps {

		private final Properties fixture;

		private final Map<String, LuaScript> registered = new LinkedHashMap<>();

		private final List<ScriptCall> calls = new ArrayList<>();

		private RecordingScriptOps(Properties fixture) {
			this.fixture = fixture;
		}

		@Override
		public void register(LuaScript script) {
			this.registered.put(script.getName(), script);
		}

		@Override
		public <T> T execute(String name, List<String> keys, List<Object> args, Class<T> resultType) {
			byte[] reply = executeRaw(name, keys, args);
			return (reply != null) ? resultType.cast(new String(reply, StandardCharsets.UTF_8)) : null;
		}

		@Override
		public byte[] executeRaw(String name, List<String> keys, List<Object> args) {
			this.calls.add(new ScriptCall(name, keys, args));
			String reply;
			if (BloomScripts.ENSURE_SCRIPT.equals(name)) {
				reply = "0";
			}
			else if (BloomScripts.CURRENT_SCRIPT.equals(name)) {
				reply = this.fixture.getProperty("current.reply");
			}
			else if (BloomScripts.ADD_SCRIPT.equals(name)) {
				reply = "7 1";
			}
			else {
				throw new UnsupportedOperationException(name);
			}
			return (reply != null) ? reply.getBytes(StandardCharsets.UTF_8) : null;
		}

		@Override
		public <T> T eval(String source, List<String> keys, List<Object> args, Class<T> resultType) {
			throw new UnsupportedOperationException("eval");
		}

		@Override
		public boolean isRegistered(String name) {
			return this.registered.containsKey(name);
		}

		private LuaScript registered(String name) {
			return this.registered.get(name);
		}

		private ScriptCall only(String name) {
			List<ScriptCall> matches = this.calls.stream()
				.filter((call) -> call.name.equals(name))
				.collect(Collectors.toList());
			assertThat(matches).hasSize(1);
			return matches.get(0);
		}

	}

	private static final class DirectScope implements EasyRedisWorkScope {

		@Override
		public String scopeId() {
			return "golden";
		}

		@Override
		public WorkToken capture() {
			return new DirectToken();
		}

		@Override
		public boolean isAccepting() {
			return true;
		}

		@Override
		public void close() {
		}

	}

	private static final class DirectToken implements WorkToken {

		@Override
		public void run(Runnable task) {
			task.run();
		}

		@Override
		public <T> T call(Callable<T> task) throws Exception {
			return task.call();
		}

		@Override
		public void close() {
		}

	}

}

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
package io.github.easyredis.cache;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PubSubOps;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.ops.ScriptOps;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkToken;
import io.github.easyredis.core.script.LuaScript;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

import static org.assertj.core.api.Assertions.assertThat;

class CacheFormatCompatibilityTests {

	private final Properties fixture = new Properties();

	@BeforeEach
	void loadCheckedInFixture() throws IOException {
		try (InputStream input = getClass().getResourceAsStream("/compatibility/cache-format-v1.properties")) {
			assertThat(input).as("checked-in cache v1 fixture").isNotNull();
			this.fixture.load(input);
		}
		assertThat(this.fixture.getProperty("format.version")).isEqualTo("1");
	}

	@Test
	void pinsV1KeysHashFieldsPutArgumentsAndInvalidationMessages() {
		RecordingClient client = new RecordingClient(this.fixture);
		try (MultiLevelCache<String, String> cache = cache(client)) {
			long version = cache.put(value("cache.key"), value("value"), 41);
			assertThat(version).isEqualTo(longValue("put.reply"));
			long invalidatedVersion = cache.invalidate(value("cache.key"));
			assertThat(invalidatedVersion).isEqualTo(longValue("invalidate.reply"));

			List<ScriptCall> puts = client.scripts.calls(CacheScripts.PUT);
			assertThat(puts).hasSize(2);
			assertThat(puts.get(0).keys).containsExactly(value("data.key"), value("version.key"));
			assertThat(wireValues(puts.get(0).arguments)).isEqualTo(value("put.argv"));
			assertThat(puts.get(1).keys).containsExactly(value("data.key"), value("version.key"));
			assertThat(wireValues(puts.get(1).arguments)).isEqualTo(value("invalidate.argv"));
			assertThat(client.pubSub.publications).containsExactly(
					new Publication(value("invalidate.channel"), value("put.publish")),
					new Publication(value("invalidate.channel"), value("invalidate.publish")));
			assertThat(client.pubSub.subscriptions).containsExactly(value("invalidate.channel"));
			assertThat(hashFields(client.scripts.registered(CacheScripts.PUT), "HSET", 2))
				.containsExactlyElementsOf(csv("data.hashFields"));
			assertThat(hashFields(client.scripts.registered(CacheScripts.GET), "HMGET", 1))
				.containsExactlyElementsOf(csv("data.hashFields"));
		}
	}

	@Test
	void decodesTheSixFieldV1GetReply() {
		RecordingClient client = new RecordingClient(this.fixture);
		try (MultiLevelCache<String, String> cache = cache(client)) {
			CacheGetResult<String> result = cache.get(value("cache.key"));
			assertThat(result.isFound()).isTrue();
			assertThat(result.getValue()).isEqualTo(value("value"));
			assertThat(result.isNullValue()).isFalse();
			assertThat(result.getVersion()).isEqualTo(longValue("get.version"));
			assertThat(result.getSource()).isEqualTo(CacheSource.REMOTE);
			assertThat(result.isStale()).isFalse();
			ScriptCall get = client.scripts.only(CacheScripts.GET);
			assertThat(get.keys).containsExactly(value("data.key"));
			assertThat(get.arguments).isEmpty();
			assertThat(csv("data.hashFields")).containsExactly("version", "kind", "ttlNanos", "serializer", "payload",
					"dataVersion");
			assertThat(value("get.reply").split(" ", -1)).hasSize(6);
			assertThat(value("get.reply").split(" ", -1)[5]).isEqualTo(value("get.dataVersion"));
		}
	}

	@Test
	void replacementRetainsKeyMappingForHigherVersionInvalidation() throws Exception {
		RecordingClient client = new RecordingClient(this.fixture);
		try (MultiLevelCache<String, String> cache = cache(client)) {
			String key = value("cache.key");
			assertThat(cache.put(key, "warm")).isEqualTo(7);
			this.fixture.setProperty("put.reply", "8");
			assertThat(cache.put(key, "replacement")).isEqualTo(8);
			assertThat(ForkJoinPool.commonPool().awaitQuiescence(2, TimeUnit.SECONDS)).isTrue();

			String payload = Base64.getEncoder().encodeToString("remote-new".getBytes(StandardCharsets.UTF_8));
			this.fixture.setProperty("get.reply", "9 V 60000000000 golden " + payload + " 42");
			Method invalidation = MultiLevelCacheImpl.class.getDeclaredMethod("onInvalidation", String.class);
			invalidation.setAccessible(true);
			invalidation.invoke(cache, key + ":9");

			CacheGetResult<String> result = cache.get(key);
			assertThat(result.getValue()).isEqualTo("remote-new");
			assertThat(result.getSource()).isEqualTo(CacheSource.REMOTE);
			assertThat(result.getVersion()).isEqualTo(9);
			assertThat(client.scripts.only(CacheScripts.GET)).isNotNull();
		}
	}

	private MultiLevelCache<String, String> cache(RecordingClient client) {
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(60))
			.ttlJitter(Duration.ZERO)
			.nullTtl(Duration.ofSeconds(5))
			.build();
		return MultiLevelCaches
			.<String, String>builder(client.client, value("cache.name"), (key) -> CacheLoadResult.notFound())
			.serializer(new GoldenSerializer(value("serializer.id")))
			.keyEncoder(CacheKeyEncoder.stringKeys())
			.valueType(String.class)
			.settings(settings)
			.build();
	}

	private String value(String key) {
		String value = this.fixture.getProperty(key);
		assertThat(value).as("fixture property %s", key).isNotNull();
		return value;
	}

	private long longValue(String key) {
		return Long.parseLong(value(key));
	}

	private List<String> csv(String key) {
		return Arrays.asList(value(key).split(",", -1));
	}

	private static String wireValues(List<Object> arguments) {
		return arguments.stream().map(String::valueOf).collect(Collectors.joining("|"));
	}

	private static List<String> hashFields(LuaScript script, String command, int step) {
		String prefix = "redis.call('" + command + "', KEYS[1], ";
		String source = script.getSource();
		assertThat(source).contains(prefix);
		int start = source.indexOf(prefix) + prefix.length();
		String[] tokens = source.substring(start, source.indexOf(')', start)).split(", ");
		List<String> fields = new ArrayList<>();
		for (int index = 0; index < tokens.length; index += step) {
			String token = tokens[index];
			fields.add(token.substring(1, token.length() - 1));
		}
		return fields;
	}

	@SuppressWarnings("unchecked")
	private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler);
	}

	private static final class GoldenSerializer implements EasyRedisSerializer {

		private final String id;

		private GoldenSerializer(String id) {
			this.id = id;
		}

		@Override
		public String serializerId() {
			return this.id;
		}

		@Override
		public byte[] serialize(Object obj) {
			return ((String) obj).getBytes(StandardCharsets.UTF_8);
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T deserialize(byte[] bytes, Type type) {
			assertThat(type).isEqualTo(String.class);
			return (T) new String(bytes, StandardCharsets.UTF_8);
		}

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

	private static final class Publication {

		private final String channel;

		private final Object message;

		private Publication(String channel, Object message) {
			this.channel = channel;
			this.message = message;
		}

		@Override
		public boolean equals(Object other) {
			if (!(other instanceof Publication)) {
				return false;
			}
			Publication that = (Publication) other;
			return this.channel.equals(that.channel) && this.message.equals(that.message);
		}

		@Override
		public int hashCode() {
			return 31 * this.channel.hashCode() + this.message.hashCode();
		}

		@Override
		public String toString() {
			return this.channel + " -> " + this.message;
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
			throw new UnsupportedOperationException(name);
		}

		@Override
		public byte[] executeRaw(String name, List<String> keys, List<Object> args) {
			this.calls.add(new ScriptCall(name, keys, args));
			String reply;
			if (CacheScripts.PUT.equals(name)) {
				reply = this.fixture.getProperty("V".equals(args.get(0)) ? "put.reply" : "invalidate.reply");
			}
			else if (CacheScripts.GET.equals(name)) {
				reply = this.fixture.getProperty("get.reply");
			}
			else {
				throw new UnsupportedOperationException(name);
			}
			return reply.getBytes(StandardCharsets.UTF_8);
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

		private List<ScriptCall> calls(String name) {
			return this.calls.stream().filter((call) -> call.name.equals(name)).collect(Collectors.toList());
		}

		private ScriptCall only(String name) {
			List<ScriptCall> matches = calls(name);
			assertThat(matches).hasSize(1);
			return matches.get(0);
		}

	}

	private static final class RecordingPubSubOps {

		private final List<Publication> publications = new ArrayList<>();

		private final List<String> subscriptions = new ArrayList<>();

		private final PubSubOps ops = proxy(PubSubOps.class, (instance, method, arguments) -> {
			switch (method.getName()) {
				case "publish":
					this.publications.add(new Publication((String) arguments[0], arguments[1]));
					return 1L;
				case "subscribe":
					String channel = (String) arguments[0];
					this.subscriptions.add(channel);
					return subscription(channel);
				default:
					throw new UnsupportedOperationException(method.getName());
			}
		});

		private static PubSubSubscription subscription(String channel) {
			AtomicBoolean active = new AtomicBoolean(true);
			return new PubSubSubscription() {
				@Override
				public String getChannel() {
					return channel;
				}

				@Override
				public boolean isActive() {
					return active.get();
				}

				@Override
				public void close() {
					active.set(false);
				}
			};
		}

	}

	private static final class RecordingClient {

		private final RecordingScriptOps scripts;

		private final RecordingPubSubOps pubSub = new RecordingPubSubOps();

		private final EasyRedisClient client;

		private RecordingClient(Properties fixture) {
			this.scripts = new RecordingScriptOps(fixture);
			EasyRedisWorkScope scope = new DirectScope();
			this.client = proxy(EasyRedisClient.class, (instance, method, arguments) -> {
				switch (method.getName()) {
					case "script":
						return this.scripts;
					case "pubSub":
						return this.pubSub.ops;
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
						return "GoldenCacheClient";
					default:
						throw new UnsupportedOperationException(method.getName());
				}
			});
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

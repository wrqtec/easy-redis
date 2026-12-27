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
package io.github.easyredis.ratelimit;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.ScriptOps;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkToken;

/**
 * Deterministic in-memory Redis script boundary shared by module and Boot aspect tests.
 */
public final class RateLimitTestSupport {

	private RateLimitTestSupport() {
	}

	/**
	 * Controllable server implementing the same integer model and single-bulk protocol.
	 */
	public static final class Server {

		private final Map<String, TokenState> tokens = new ConcurrentHashMap<>();

		private final Map<String, WindowState> windows = new ConcurrentHashMap<>();

		private final Set<String> scripts = Collections.synchronizedSet(new LinkedHashSet<>());

		private final AtomicBoolean failNext = new AtomicBoolean();

		private final RecordingMetrics metrics = new RecordingMetrics();

		private final StubScope scope = new StubScope();

		private long nowMicros = 1_700_000_000_000_000L;

		private final EasyRedisClient client;

		public Server() {
			ScriptOps scriptOps = new ServerScripts();
			this.client = (EasyRedisClient) Proxy.newProxyInstance(EasyRedisClient.class.getClassLoader(),
					new Class<?>[] { EasyRedisClient.class }, new InvocationHandler() {
						@Override
						public Object invoke(Object proxy, Method method, Object[] args) {
							switch (method.getName()) {
								case "script":
									return scriptOps;
								case "openScope":
									return scope;
								case "metrics":
									return metrics;
								case "getInstanceName":
									return "test-instance";
								case "close":
									return null;
								case "toString":
									return "RateLimitTestClient";
								default:
									throw new UnsupportedOperationException(method.getName());
							}
						}
					});
		}

		public EasyRedisClient client() {
			return this.client;
		}

		public RecordingMetrics metrics() {
			return this.metrics;
		}

		public synchronized void advanceMicros(long delta) {
			this.nowMicros += delta;
		}

		public synchronized void setNowMicros(long value) {
			this.nowMicros = value;
		}

		public void failNext() {
			this.failNext.set(true);
		}

		public Set<String> registeredScripts() {
			synchronized (this.scripts) {
				return new LinkedHashSet<>(this.scripts);
			}
		}

		public boolean scopeClosed() {
			return this.scope.closed.get();
		}

		public synchronized List<Long> tokenBalances() {
			List<Long> values = new ArrayList<>();
			for (TokenState state : this.tokens.values()) {
				values.add(state.tokens);
			}
			return values;
		}

		private synchronized String token(List<Object> args) {
			String signature = args.get(0).toString();
			long capacity = number(args.get(1));
			long rate = number(args.get(2));
			long period = number(args.get(3));
			long cost = number(args.get(4));
			String key = ThreadLocalKey.get();
			TokenState state = this.tokens.computeIfAbsent(key, ignored -> new TokenState());
			if (!signature.equals(state.signature)) {
				state.signature = signature;
				state.tokens = capacity;
				state.updated = this.nowMicros;
				state.remainder = 0;
			}
			long rollback = 0;
			long elapsed = this.nowMicros - state.updated;
			if (elapsed < 0) {
				rollback = 1;
				elapsed = 0;
			}
			else {
				state.updated = this.nowMicros;
				long deficit = capacity - state.tokens;
				if (elapsed > 0 && deficit > 0) {
					long whole = elapsed / period;
					long rem = elapsed % period;
					if (whole > deficit / rate) {
						state.tokens = capacity;
						state.remainder = 0;
					}
					else {
						long numerator = rem * rate + state.remainder;
						long refill = whole * rate + numerator / period;
						state.tokens = Math.min(capacity, state.tokens + refill);
						state.remainder = numerator % period;
						if (state.tokens == capacity) {
							state.remainder = 0;
						}
					}
				}
				else if (deficit == 0) {
					state.remainder = 0;
				}
			}
			int allowed = 0;
			if (state.tokens >= cost) {
				state.tokens -= cost;
				allowed = 1;
			}
			return allowed + " " + state.tokens + " " + state.remainder + " " + rollback + " " + this.nowMicros + " "
					+ state.updated;
		}

		private synchronized String window(List<Object> args) {
			long capacity = number(args.get(0));
			long window = number(args.get(1));
			int cost = (int) number(args.get(2));
			String requestId = args.get(3).toString();
			int maxEntries = (int) number(args.get(5));
			String key = ThreadLocalKey.get();
			WindowState state = this.windows.computeIfAbsent(key, ignored -> new WindowState());
			long previous = state.entries.isEmpty() ? 0L : state.entries.lastKey();
			long rollback = (previous > this.nowMicros) ? 1L : 0L;
			state.entries.headMap(this.nowMicros - window, true).clear();
			long count = state.count();
			int allowed = 0;
			if (count + cost <= capacity) {
				if (count + cost > maxEntries) {
					return "2 " + Math.max(0, capacity - count) + " " + rollback + " " + this.nowMicros + " 0 0 "
							+ previous;
				}
				for (int i = 0; i < cost; i++) {
					state.entries.computeIfAbsent(this.nowMicros, ignored -> new ArrayList<>())
						.add(requestId + ":" + i);
				}
				count += cost;
				allowed = 1;
			}
			long retryScore = this.nowMicros;
			if (allowed == 0) {
				long index = count + cost - capacity - 1;
				for (Map.Entry<Long, List<String>> entry : state.entries.entrySet()) {
					if (index < entry.getValue().size()) {
						retryScore = entry.getKey();
						break;
					}
					index -= entry.getValue().size();
				}
			}
			long resetScore = state.entries.isEmpty() ? -1L : state.entries.lastKey();
			return allowed + " " + Math.max(0, capacity - count) + " " + rollback + " " + this.nowMicros + " "
					+ retryScore + " " + resetScore + " " + previous;
		}

		private static long number(Object value) {
			return Long.parseLong(value.toString());
		}

		private final class ServerScripts implements ScriptOps {

			@Override
			public void register(io.github.easyredis.core.script.LuaScript script) {
				Server.this.scripts.add(script.getName());
			}

			@Override
			public <T> T execute(String name, List<String> keys, List<Object> args, Class<T> resultType) {
				if (Server.this.failNext.compareAndSet(true, false)) {
					throw new IllegalStateException("simulated Redis failure");
				}
				if (keys.size() != 1) {
					throw new IllegalArgumentException("rate-limit scripts require one key");
				}
				ThreadLocalKey.set(keys.get(0));
				try {
					String raw;
					if (RateLimitScripts.TOKEN_BUCKET_SCRIPT.equals(name)) {
						raw = Server.this.token(args);
					}
					else if (RateLimitScripts.SLIDING_WINDOW_SCRIPT.equals(name)) {
						raw = Server.this.window(args);
					}
					else {
						throw new IllegalArgumentException("unknown script " + name);
					}
					return resultType.cast(raw);
				}
				finally {
					ThreadLocalKey.clear();
				}
			}

			@Override
			public byte[] executeRaw(String name, List<String> keys, List<Object> args) {
				return execute(name, keys, args, String.class).getBytes(StandardCharsets.UTF_8);
			}

			@Override
			public <T> T eval(String source, List<String> keys, List<Object> args, Class<T> resultType) {
				throw new UnsupportedOperationException("arbitrary eval is disabled");
			}

			@Override
			public boolean isRegistered(String name) {
				return Server.this.scripts.contains(name);
			}

		}

	}

	/** Thread-local dispatch key used only inside the synchronized script simulation. */
	private static final class ThreadLocalKey {

		private static final ThreadLocal<String> VALUE = new ThreadLocal<>();

		static String get() {
			return VALUE.get();
		}

		static void set(String key) {
			VALUE.set(key);
		}

		static void clear() {
			VALUE.remove();
		}

	}

	private static final class TokenState {

		private String signature;

		private long tokens;

		private long updated;

		private long remainder;

	}

	private static final class WindowState {

		private final TreeMap<Long, List<String>> entries = new TreeMap<>();

		private long count() {
			long count = 0;
			for (List<String> values : this.entries.values()) {
				count += values.size();
			}
			return count;
		}

	}

	/** In-memory metric counters. */
	public static final class RecordingMetrics implements EasyRedisMetrics {

		private long rejected;

		private long failures;

		private long failOpen;

		private long rollbacks;

		@Override
		public synchronized void recordRateLimitRejection() {
			this.rejected++;
		}

		@Override
		public synchronized void recordRateLimitFailure() {
			this.failures++;
		}

		@Override
		public synchronized void recordRateLimitFailOpen() {
			this.failOpen++;
		}

		@Override
		public synchronized void recordRateLimitClockRollback() {
			this.rollbacks++;
		}

		@Override
		public void recordCommand(String command, io.github.easyredis.core.metrics.CommandOutcome outcome,
				java.time.Duration elapsed) {
		}

		@Override
		public void recordSlowCommand(String command) {
		}

		public synchronized long rejected() {
			return this.rejected;
		}

		public synchronized long failures() {
			return this.failures;
		}

		public synchronized long failOpen() {
			return this.failOpen;
		}

		public synchronized long rollbacks() {
			return this.rollbacks;
		}

	}

	private static final class StubScope implements EasyRedisWorkScope {

		private final AtomicBoolean closed = new AtomicBoolean();

		@Override
		public String scopeId() {
			return "rate-test";
		}

		@Override
		public WorkToken capture() {
			if (this.closed.get()) {
				throw new IllegalStateException("scope closed");
			}
			return new WorkToken() {
				private final AtomicBoolean done = new AtomicBoolean();

				@Override
				public void run(Runnable task) {
					task.run();
				}

				@Override
				public <T> T call(java.util.concurrent.Callable<T> task) throws Exception {
					if (!this.done.compareAndSet(false, true)) {
						throw new IllegalStateException("token consumed");
					}
					return task.call();
				}

				@Override
				public void close() {
					this.done.set(true);
				}
			};
		}

		@Override
		public boolean isAccepting() {
			return !this.closed.get();
		}

		@Override
		public void close() {
			this.closed.set(true);
		}

	}

}

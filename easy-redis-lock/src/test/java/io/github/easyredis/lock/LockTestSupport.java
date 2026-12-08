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
package io.github.easyredis.lock;

import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.easyredis.core.health.RedisHealth;
import io.github.easyredis.core.health.RedisHealthChecker;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkToken;

/**
 * Test scaffolding: a stub {@link EasyRedisClient} that exposes the script and Pub/Sub
 * stubs plus a simple scope implementation with explicit invalidate/accepting control,
 * and a {@link FakeTicker} for deterministic monotonic time.
 */
final class LockTestSupport {

	private LockTestSupport() {
	}

	/**
	 * Manually advanced monotonic clock; {@code advance} moves time forward so tests can
	 * simulate GC pauses and lease expiry deterministically.
	 */
	static final class FakeTicker {

		private volatile long nanos;

		long getAsLong() {
			return this.nanos;
		}

		void advanceMillis(long millis) {
			this.nanos += millis * 1_000_000L;
		}

	}

	/**
	 * Single-use work token mirroring the core semantics.
	 */
	static final class StubWorkToken implements WorkToken {

		private final StubScope scope;

		private final AtomicBoolean consumed = new AtomicBoolean();

		StubWorkToken(StubScope scope) {
			this.scope = scope;
		}

		@Override
		public void run(Runnable task) {
			begin();
			try {
				task.run();
			}
			finally {
				this.scope.references.decrementAndGet();
			}
		}

		@Override
		public <T> T call(Callable<T> task) throws Exception {
			begin();
			try {
				return task.call();
			}
			finally {
				this.scope.references.decrementAndGet();
			}
		}

		private void begin() {
			if (!this.consumed.compareAndSet(false, true)) {
				throw new IllegalStateException("work token already completed; a token is single-use");
			}
			if (this.scope.invalidated.get()) {
				this.scope.references.decrementAndGet();
				throw new io.github.easyredis.core.exception.ScopeInvalidatedException("test",
						"work scope " + this.scope.scopeId() + " was invalidated by a drain timeout");
			}
		}

		@Override
		public void close() {
			if (this.consumed.compareAndSet(false, true)) {
				this.scope.references.decrementAndGet();
			}
		}

	}

	/**
	 * Reference-counted scope stub.
	 */
	static final class StubScope implements EasyRedisWorkScope {

		private final AtomicInteger references = new AtomicInteger();

		private final AtomicBoolean accepting = new AtomicBoolean(true);

		private final AtomicBoolean invalidated = new AtomicBoolean();

		private final AtomicBoolean closed = new AtomicBoolean();

		@Override
		public String scopeId() {
			return "test-scope";
		}

		@Override
		public WorkToken capture() {
			if (!this.accepting.get() || this.closed.get()) {
				throw new io.github.easyredis.core.exception.ScopeInvalidatedException("test",
						"work scope test-scope is closed");
			}
			this.references.incrementAndGet();
			if (this.invalidated.get()) {
				this.references.decrementAndGet();
				throw new io.github.easyredis.core.exception.ScopeInvalidatedException("test",
						"work scope test-scope was invalidated by a drain timeout");
			}
			return new StubWorkToken(this);
		}

		@Override
		public boolean isAccepting() {
			return this.accepting.get() && !this.closed.get();
		}

		int activeReferences() {
			return this.references.get();
		}

		void invalidate() {
			this.invalidated.set(true);
		}

		@Override
		public void close() {
			this.closed.set(true);
		}

	}

	/**
	 * Stub client wiring the script/PubSub/scope stubs together.
	 */
	static final class StubClient {

		private final ScriptStubs.StubScriptOps scripts = new ScriptStubs.StubScriptOps();

		private final PubSubStubs.StubPubSubOps pubSub = new PubSubStubs.StubPubSubOps();

		private final StubScope scope = new StubScope();

		private final RedisHealthChecker health = new RedisHealthChecker() {
			@Override
			public String instanceName() {
				return "test-instance";
			}

			@Override
			public RedisHealth check() {
				return RedisHealth.up();
			}
		};

		private final EasyRedisClient client;

		StubClient() {
			this.client = ScriptStubs.proxy(EasyRedisClient.class, new ScriptStubs.Dispatch() {
				@Override
				Object doInvoke(Method method, Object[] args) {
					switch (method.getName()) {
						case "script":
							return StubClient.this.scripts;
						case "pubSub":
							return StubClient.this.pubSub;
						case "openScope":
							return StubClient.this.scope;
						case "health":
						case "healthChecker":
							return StubClient.this.health;
						case "metrics":
							return EasyRedisMetrics.noop();
						case "getInstanceName":
							return "test-instance";
						case "close":
							StubClient.this.scope.accepting.set(false);
							StubClient.this.scope.invalidate();
							return null;
						default:
							throw new UnsupportedOperationException(method.getName());
					}
				}
			});
		}

		EasyRedisClient client() {
			return this.client;
		}

		ScriptStubs.StubScriptOps scripts() {
			return this.scripts;
		}

		PubSubStubs.StubPubSubOps pubSub() {
			return this.pubSub;
		}

		StubScope scope() {
			return this.scope;
		}

	}

}

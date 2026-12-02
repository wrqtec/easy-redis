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
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PubSubMessage;
import io.github.easyredis.core.ops.PubSubMessageListener;
import io.github.easyredis.core.ops.PubSubOps;
import io.github.easyredis.core.ops.PubSubOverflowHandler;
import io.github.easyredis.core.ops.PubSubOverflowPolicy;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.ops.ScriptOps;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkToken;

/**
 * Self-contained in-memory Redis lock server for the Boot aspect tests (ER-204/205):
 * simulates the acquire/renew/release script semantics, the release Pub/Sub channel and
 * the work scope, so no real Redis connection is needed. Multiple {@code StubClient}
 * handles can share one server to simulate competing processes.
 *
 * <p>
 * This class intentionally lives in the {@code io.github.easyredis.lock} package of the
 * test sources (not in the lock module) so it can implement the same semantics as the
 * lock module stubs without any cross-module test-jar dependency.
 *
 * @author Easy Redis contributors
 */
public final class AspectLockServer {

	private static final String ACQUIRE = "easyredis.lock.acquire";

	private static final String RENEW = "easyredis.lock.renew";

	private static final String RELEASE = "easyredis.lock.release";

	private final ConcurrentMap<String, Entry> entries = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, List<PubSubMessageListener>> listeners = new ConcurrentHashMap<>();

	private final AtomicLong fencingCounter = new AtomicLong();

	private final AtomicLong clock = new AtomicLong();

	private final AtomicBoolean subscribeAllowed = new AtomicBoolean(true);

	private volatile boolean failRenewals;

	private final StubScope scope = new StubScope();

	private final EasyRedisClient client;

	public AspectLockServer() {
		ScriptOps scriptOps = new ServerScriptOps();
		PubSubOps pubSubOps = new ServerPubSubOps();
		this.client = ScriptStubs.proxy(EasyRedisClient.class, new ScriptStubs.Dispatch() {
			@Override
			Object doInvoke(Method method, Object[] args) {
				switch (method.getName()) {
					case "script":
						return scriptOps;
					case "pubSub":
						return pubSubOps;
					case "openScope":
						return AspectLockServer.this.scope;
					case "getInstanceName":
						return "test-instance";
					case "close":
						return null;
					default:
						throw new UnsupportedOperationException(method.getName());
				}
			}
		});
	}

	public EasyRedisClient client() {
		return this.client;
	}

	StubScope scope() {
		return this.scope;
	}

	/**
	 * Simulate renewal failures (Redis error on the renew script).
	 */
	void setFailRenewals(boolean fail) {
		this.failRenewals = fail;
	}

	/**
	 * Simulate the pub/sub channel closing (notification subscription refused).
	 */
	void setSubscribeAllowed(boolean allowed) {
		this.subscribeAllowed.set(allowed);
	}

	void advanceServerTime(long millis) {
		this.clock.addAndGet(millis);
	}

	public boolean isLocked(String lockName) {
		Entry entry = this.entries.get(lockName);
		return entry != null && entry.expiresAt > this.clock.get();
	}

	public long fencingToken(String lockName) {
		Entry entry = this.entries.get(lockName);
		return (entry != null) ? entry.fencing : -1;
	}

	public int holdCount(String lockName) {
		Entry entry = this.entries.get(lockName);
		return (entry != null && entry.expiresAt > this.clock.get()) ? entry.holdCount : 0;
	}

	int subscriptionCount(String channel) {
		List<PubSubMessageListener> targets = this.listeners.get(channel);
		return (targets != null) ? targets.size() : 0;
	}

	private synchronized String acquire(String lockName, List<Object> args) {
		long now = this.clock.get();
		long lease = Long.parseLong(args.get(1).toString());
		boolean fencing = "1".equals(args.get(2).toString());
		String owner = args.get(0).toString();
		Entry entry = this.entries.get(lockName);
		if (entry != null && entry.expiresAt <= now) {
			this.entries.remove(lockName);
			entry = null;
		}
		if (entry != null) {
			if (!entry.owner.equals(owner)) {
				return "0  " + seconds() + " 0";
			}
			entry.holdCount += 1;
			entry.expiresAt = now + lease;
			return "1 " + fenceText(entry) + seconds() + " 0";
		}
		entry = new Entry(owner, 1, now + lease, fencing ? this.fencingCounter.incrementAndGet() : -1);
		this.entries.put(lockName, entry);
		return "1 " + fenceText(entry) + seconds() + " 0";
	}

	private synchronized String renew(String lockName, List<Object> args) {
		long now = this.clock.get();
		Entry entry = this.entries.get(lockName);
		if (entry == null || entry.expiresAt <= now || !entry.owner.equals(args.get(0).toString())) {
			return "0  " + seconds() + " 0";
		}
		entry.expiresAt = now + Long.parseLong(args.get(1).toString());
		return "1  " + seconds() + " 0";
	}

	private synchronized String release(String lockName, List<Object> args) {
		long now = this.clock.get();
		Entry entry = this.entries.get(lockName);
		if (entry == null || entry.expiresAt <= now || !entry.owner.equals(args.get(0).toString())
				|| entry.holdCount != Integer.parseInt(args.get(1).toString())) {
			return "0  " + seconds() + " 0";
		}
		entry.holdCount -= 1;
		if (entry.holdCount > 0) {
			return "1  " + seconds() + " 0";
		}
		this.entries.remove(lockName);
		publish("easyredis:lock:notify:" + lockName, lockName);
		return "2  " + seconds() + " 0";
	}

	private static String fenceText(Entry entry) {
		return ((entry.fencing > 0) ? entry.fencing : "") + " ";
	}

	private long seconds() {
		return this.clock.get() / 1000L + 1;
	}

	private void publish(String channel, String value) {
		List<PubSubMessageListener> targets = this.listeners.get(channel);
		if (targets == null) {
			return;
		}
		PubSubMessage message = newMessage(channel, value);
		for (PubSubMessageListener listener : targets) {
			listener.onMessage(message);
		}
	}

	private static PubSubMessage newMessage(String channel, String value) {
		try {
			java.lang.reflect.Constructor<PubSubMessage> constructor = PubSubMessage.class.getDeclaredConstructor(
					String.class, String.class, String.class, byte[].class, java.util.function.BiFunction.class);
			constructor.setAccessible(true);
			return constructor.newInstance("test", channel, null, value.getBytes(StandardCharsets.UTF_8), null);
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * One lock hash entry.
	 */
	private static final class Entry {

		private final String owner;

		private int holdCount;

		private volatile long expiresAt;

		private final long fencing;

		Entry(String owner, int holdCount, long expiresAt, long fencing) {
			this.owner = owner;
			this.holdCount = holdCount;
			this.expiresAt = expiresAt;
			this.fencing = fencing;
		}

	}

	/**
	 * Script stub dispatching to the server semantics.
	 */
	private final class ServerScriptOps implements ScriptOps {

		@Override
		public void register(io.github.easyredis.core.script.LuaScript script) {
			// registration is a no-op in the simulation
		}

		@Override
		public <T> T execute(String name, List<String> keys, List<Object> args, Class<T> resultType) {
			String reply = dispatch(name, keys, args);
			return (reply != null) ? resultType.cast(reply) : null;
		}

		@Override
		public byte[] executeRaw(String name, List<String> keys, List<Object> args) {
			String reply = dispatch(name, keys, args);
			return (reply != null) ? reply.getBytes(StandardCharsets.UTF_8) : null;
		}

		private String dispatch(String name, List<String> keys, List<Object> args) {
			switch (name) {
				case ACQUIRE:
					return acquire(keys.get(0), args);
				case RENEW:
					if (AspectLockServer.this.failRenewals) {
						throw new IllegalStateException("simulated renew failure");
					}
					return renew(keys.get(0), args);
				case RELEASE:
					return release(keys.get(0), args);
				default:
					throw new UnsupportedOperationException("script " + name);
			}
		}

		@Override
		public <T> T eval(String source, List<String> keys, List<Object> args, Class<T> resultType) {
			throw new UnsupportedOperationException("arbitrary eval is disabled");
		}

		@Override
		public boolean isRegistered(String name) {
			return true;
		}

	}

	/**
	 * Pub/Sub stub delivering release notifications synchronously.
	 */
	private final class ServerPubSubOps implements PubSubOps {

		@Override
		public long publish(String channel, Object value) {
			AspectLockServer.this.publish(channel, value.toString());
			return 1;
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener) {
			if (!AspectLockServer.this.subscribeAllowed.get()) {
				throw new IllegalStateException("simulated subscription refusal");
			}
			List<PubSubMessageListener> targets = AspectLockServer.this.listeners.computeIfAbsent(channel,
					(key) -> new java.util.concurrent.CopyOnWriteArrayList<>());
			targets.add(listener);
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
					if (active.compareAndSet(true, false)) {
						targets.remove(listener);
					}
				}
			};
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener,
				PubSubOverflowPolicy overflowPolicy) {
			return subscribe(channel, listener);
		}

		@Override
		public PubSubSubscription subscribe(String channel, PubSubMessageListener listener,
				PubSubOverflowHandler overflowHandler) {
			return subscribe(channel, listener);
		}

		// Lock waiters only ever use exact-channel subscriptions; the pattern variants
		// register under the literal pattern and never match a published channel.
		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener) {
			return subscribe(pattern, listener);
		}

		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
				PubSubOverflowPolicy overflowPolicy) {
			return subscribe(pattern, listener);
		}

		@Override
		public PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
				PubSubOverflowHandler overflowHandler) {
			return subscribe(pattern, listener);
		}

	}

	/**
	 * Reference-counted work scope stub.
	 */
	static final class StubScope implements EasyRedisWorkScope {

		private final AtomicInteger references = new AtomicInteger();

		private final AtomicBoolean closed = new AtomicBoolean();

		@Override
		public String scopeId() {
			return "aspect-test-scope";
		}

		@Override
		public WorkToken capture() {
			if (this.closed.get()) {
				throw new io.github.easyredis.core.exception.ScopeInvalidatedException("test", "work scope is closed");
			}
			this.references.incrementAndGet();
			return new StubWorkToken(this);
		}

		@Override
		public boolean isAccepting() {
			return !this.closed.get();
		}

		int activeReferences() {
			return this.references.get();
		}

		@Override
		public void close() {
			this.closed.set(true);
		}

	}

	/**
	 * Single-use work token.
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
		public <T> T call(java.util.concurrent.Callable<T> task) throws Exception {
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
				throw new IllegalStateException("work token already completed");
			}
		}

		@Override
		public void close() {
			if (this.consumed.compareAndSet(false, true)) {
				this.scope.references.decrementAndGet();
			}
		}

	}

}

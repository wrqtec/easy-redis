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

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory model of the Redis-side semantics of the lock Lua scripts (ER-200): a lock is
 * a single hash with owner/count/fence fields guarded by a lease; the fencing counter
 * lives on a derived same-hash-tag key. All methods are synchronized, mirroring the
 * atomicity a real Lua execution provides. Tests use this model to drive
 * {@link ScriptStubs.StubScriptOps} handlers.
 */
final class FakeLockRedis {

	/**
	 * One lock hash entry.
	 */
	static final class Entry {

		final String owner;

		int count;

		final long fence;

		long expiresAtMillis;

		Entry(String owner, int count, long fence, long expiresAtMillis) {
			this.owner = owner;
			this.count = count;
			this.fence = fence;
			this.expiresAtMillis = expiresAtMillis;
		}

	}

	private final Map<String, Entry> entries = new HashMap<>();

	private final Map<String, Long> counters = new HashMap<>();

	private final AtomicInteger counterIncrements = new AtomicInteger();

	private volatile long serverTimeMillis = 1_700_000_000_000L;

	/**
	 * Advance the server clock (Redis {@code TIME}).
	 * @param millis the delta
	 */
	void advanceServerTime(long millis) {
		this.serverTimeMillis += millis;
	}

	long serverTimeMillis() {
		return this.serverTimeMillis;
	}

	int counterIncrements() {
		return this.counterIncrements.get();
	}

	Entry entry(String key) {
		synchronized (this) {
			expire(key);
			return this.entries.get(key);
		}
	}

	long counterValue(String lockKey) {
		synchronized (this) {
			Long value = this.counters.get(deriveFenceKey(lockKey));
			return (value != null) ? value : 0L;
		}
	}

	/**
	 * Mirror of the server-side fence-key derivation: the hash tag of the lock key (or
	 * the whole key when there is no tag), wrapped in braces.
	 * @param lockKey the physical lock key
	 * @return the fencing counter key
	 */
	static String deriveFenceKey(String lockKey) {
		int open = lockKey.indexOf('{');
		String tag = lockKey;
		if (open >= 0) {
			int close = lockKey.indexOf('}', open + 1);
			if (close > open + 1) {
				tag = lockKey.substring(open + 1, close);
			}
		}
		return "{" + tag + "}:easyredis:fence";
	}

	private void expire(String key) {
		Entry entry = this.entries.get(key);
		if (entry != null && entry.expiresAtMillis <= this.serverTimeMillis) {
			this.entries.remove(key);
		}
	}

	private String timeFields() {
		long seconds = this.serverTimeMillis / 1000L;
		long micros = (this.serverTimeMillis % 1000L) * 1000L;
		return seconds + " " + micros;
	}

	private static String fenceField(long fence, boolean fencing) {
		return fencing ? Long.toString(fence) : "";
	}

	/**
	 * ACQUIRE semantics: first create (with conditional counter INCR) or same-owner
	 * reentry; the reentry never increments the counter again.
	 */
	synchronized String acquire(String key, String owner, long leaseMillis, boolean fencing) {
		expire(key);
		Entry entry = this.entries.get(key);
		if (entry == null) {
			long fence = -1L;
			if (fencing) {
				String counterKey = deriveFenceKey(key);
				fence = this.counters.getOrDefault(counterKey, 0L) + 1L;
				this.counters.put(counterKey, fence);
				this.counterIncrements.incrementAndGet();
			}
			this.entries.put(key, new Entry(owner, 1, fence, this.serverTimeMillis + leaseMillis));
			return "1 " + fenceField(fence, fencing) + " " + timeFields();
		}
		if (entry.owner.equals(owner)) {
			entry.count++;
			entry.expiresAtMillis = this.serverTimeMillis + leaseMillis;
			return "1 " + fenceField(entry.fence, fencing) + " " + timeFields();
		}
		return "0  " + timeFields();
	}

	/**
	 * RENEW semantics: extend the lease only for the current owner.
	 */
	synchronized String renew(String key, String owner, long leaseMillis) {
		expire(key);
		Entry entry = this.entries.get(key);
		if (entry != null && entry.owner.equals(owner)) {
			entry.expiresAtMillis = this.serverTimeMillis + leaseMillis;
			return "1  " + timeFields();
		}
		return "0  " + timeFields();
	}

	/**
	 * RELEASE semantics: verify owner and expected count; delete at zero.
	 */
	synchronized String release(String key, String owner, int expectedCount) {
		expire(key);
		Entry entry = this.entries.get(key);
		if (entry == null || !entry.owner.equals(owner) || entry.count != expectedCount) {
			return "0  " + timeFields();
		}
		if (entry.count <= 1) {
			this.entries.remove(key);
			return "2  " + timeFields();
		}
		entry.count--;
		return "1  " + timeFields();
	}

	/**
	 * CLEANUP semantics: delete only when the same token holds the entry with a reentry
	 * count of exactly one.
	 */
	synchronized String cleanup(String key, String owner) {
		expire(key);
		Entry entry = this.entries.get(key);
		if (entry != null && entry.owner.equals(owner) && entry.count == 1) {
			this.entries.remove(key);
			return "1  " + timeFields();
		}
		return "0  " + timeFields();
	}

	private static byte[] bytes(String reply) {
		return reply.getBytes(java.nio.charset.StandardCharsets.UTF_8);
	}

	/**
	 * Wire this model into the script stub as handlers for all four lock scripts.
	 * @param scripts the stub to configure
	 */
	void registerHandlers(ScriptStubs.StubScriptOps scripts) {
		scripts.on(LockScripts.ACQUIRE_LOCK_SCRIPT, (keys, args) -> bytes(acquire(keys.get(0), (String) args.get(0),
				Long.parseLong((String) args.get(1)), "1".equals(args.get(2)))));
		scripts.on(LockScripts.RENEW_LOCK_SCRIPT,
				(keys, args) -> bytes(renew(keys.get(0), (String) args.get(0), Long.parseLong((String) args.get(1)))));
		scripts.on(LockScripts.RELEASE_LOCK_SCRIPT, (keys,
				args) -> bytes(release(keys.get(0), (String) args.get(0), Integer.parseInt((String) args.get(1)))));
		scripts.on(LockScripts.CLEANUP_LOCK_SCRIPT, (keys, args) -> bytes(cleanup(keys.get(0), (String) args.get(0))));
	}

}

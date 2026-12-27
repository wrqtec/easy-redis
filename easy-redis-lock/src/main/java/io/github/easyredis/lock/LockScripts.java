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

import io.github.easyredis.core.script.LuaScript;

/**
 * Lua scripts of the lock component (design section 11.1). All scripts are registered
 * through the core {@code ScriptOps} registry at manager creation; arbitrary {@code EVAL}
 * is never used.
 *
 * <p>
 * A lock is a single Redis Hash with fields {@code owner} (owner token), {@code count}
 * (reentry count), and {@code fence} (fencing token, present only when fencing is
 * enabled), guarded by a {@code PEXPIRE} lease. Every script returns a single bulk string
 * because the core script executor uses {@code ScriptOutputType.VALUE}; fields are
 * separated by single spaces, with server time appended as
 * {@code <seconds> <microseconds>} from Redis {@code TIME} so the client can detect clock
 * drift without an extra round trip.
 *
 * @author Easy Redis contributors
 */
final class LockScripts {

	/**
	 * Registry name of the acquire script.
	 */
	static final String ACQUIRE_LOCK_SCRIPT = "easyredis.lock.acquire";

	/**
	 * Registry name of the renew script.
	 */
	static final String RENEW_LOCK_SCRIPT = "easyredis.lock.renew";

	/**
	 * Registry name of the release script.
	 */
	static final String RELEASE_LOCK_SCRIPT = "easyredis.lock.release";

	/**
	 * Registry name of the best-effort cleanup script.
	 */
	static final String CLEANUP_LOCK_SCRIPT = "easyredis.lock.cleanup";

	/**
	 * Result field separator of the single-bulk reply protocol.
	 */
	static final String FIELD_SEPARATOR = " ";

	/**
	 * Acquire result: acquired (first create or same-owner reenter).
	 */
	static final int RESULT_ACQUIRED = 1;

	/**
	 * Result: the requested operation found the lock held by another owner (or the
	 * reentry count did not match the expected count).
	 */
	static final int RESULT_NOT_HELD = 0;

	/**
	 * Release result: the reentry count was decremented but the lock is still held.
	 */
	static final int RELEASED_STILL_HELD = 1;

	/**
	 * Release result: the count reached zero and the hash was deleted.
	 */
	static final int RELEASED_DELETED = 2;

	/**
	 * Fencing token value reported to callers when fencing is disabled.
	 */
	static final long NO_FENCING = -1L;

	private static final String FENCE_DERIVATION = "local function fence_key(lockKey)\n"
			+ "  local open = string.find(lockKey, '{', 1, true)\n" + "  local tag = lockKey\n" + "  if open then\n"
			+ "    local closep = string.find(lockKey, '}', open + 1, true)\n"
			+ "    if closep and closep > open + 1 then\n" + "      tag = string.sub(lockKey, open + 1, closep - 1)\n"
			+ "    end\n" + "  end\n" + "  return '{' .. tag .. '}:easyredis:fence'\n" + "end\n";

	/**
	 * Atomically create the lock hash (INCR the same-hash-tag fencing counter when
	 * fencing is requested) or reenter as the same owner (count + 1, original fencing
	 * token, never re-INCR). ARGV: owner, leaseMillis, fencingFlag.
	 */
	static final LuaScript ACQUIRE = LuaScript.of(ACQUIRE_LOCK_SCRIPT,
			FENCE_DERIVATION + "local lockKey = KEYS[1]\n" + "local owner = ARGV[1]\n"
					+ "local leaseMs = tonumber(ARGV[2])\n" + "local fencing = ARGV[3] == '1'\n"
					+ "local current = redis.call('HGET', lockKey, 'owner')\n" + "local t = redis.call('TIME')\n"
					+ "if current == false then\n" + "  local fence = ''\n" + "  if fencing then\n"
					+ "    fence = tostring(redis.call('INCR', fence_key(lockKey)))\n" + "  end\n"
					+ "  redis.call('HSET', lockKey, 'owner', owner, 'count', 1, 'fence', fence)\n"
					+ "  redis.call('PEXPIRE', lockKey, leaseMs)\n"
					+ "  return '1 ' .. fence .. ' ' .. t[1] .. ' ' .. t[2]\n" + "elseif current == owner then\n"
					+ "  redis.call('HINCRBY', lockKey, 'count', 1)\n" + "  redis.call('PEXPIRE', lockKey, leaseMs)\n"
					+ "  local fence = redis.call('HGET', lockKey, 'fence')\n" + "  if fence == false then\n"
					+ "    fence = ''\n" + "  end\n" + "  return '1 ' .. fence .. ' ' .. t[1] .. ' ' .. t[2]\n"
					+ "else\n" + "  return '0  ' .. t[1] .. ' ' .. t[2]\n" + "end");

	/**
	 * Atomically refresh the lease when the owner still matches. ARGV: owner,
	 * leaseMillis.
	 */
	static final LuaScript RENEW = LuaScript.of(RENEW_LOCK_SCRIPT,
			"local t = redis.call('TIME')\n" + "if redis.call('HGET', KEYS[1], 'owner') == ARGV[1] then\n"
					+ "  redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2]))\n" + "  return '1 ' .. t[1] .. ' ' .. t[2]\n"
					+ "else\n" + "  return '0 ' .. t[1] .. ' ' .. t[2]\n" + "end");

	/**
	 * Atomically release one reentry level: the owner and the expected count must both
	 * match, then decrement, deleting the hash when the count reaches zero. ARGV: owner,
	 * expectedCount.
	 */
	static final LuaScript RELEASE = LuaScript.of(RELEASE_LOCK_SCRIPT,
			"local t = redis.call('TIME')\n" + "local owner = redis.call('HGET', KEYS[1], 'owner')\n"
					+ "if owner == false or owner ~= ARGV[1] then\n" + "  return '0 ' .. t[1] .. ' ' .. t[2]\n"
					+ "end\n" + "local count = tonumber(redis.call('HGET', KEYS[1], 'count'))\n"
					+ "local expected = tonumber(ARGV[2])\n" + "if count ~= expected then\n"
					+ "  return '0 ' .. t[1] .. ' ' .. t[2]\n" + "end\n" + "if count <= 1 then\n"
					+ "  redis.call('DEL', KEYS[1])\n" + "  return '2 ' .. t[1] .. ' ' .. t[2]\n" + "else\n"
					+ "  redis.call('HSET', KEYS[1], 'count', count - 1)\n" + "  return '1 ' .. t[1] .. ' ' .. t[2]\n"
					+ "end");

	/**
	 * Best-effort cleanup of an ambiguous acquisition: delete the hash only when the
	 * owner matches the token and the reentry count is exactly one. ARGV: owner.
	 */
	static final LuaScript CLEANUP = LuaScript.of(CLEANUP_LOCK_SCRIPT,
			"local t = redis.call('TIME')\n" + "if redis.call('HGET', KEYS[1], 'owner') == ARGV[1]\n"
					+ "    and redis.call('HGET', KEYS[1], 'count') == '1' then\n" + "  redis.call('DEL', KEYS[1])\n"
					+ "  return '1 ' .. t[1] .. ' ' .. t[2]\n" + "end\n" + "return '0 ' .. t[1] .. ' ' .. t[2]");

	private LockScripts() {
	}

	/**
	 * Parsed reply of a lock script.
	 */
	static final class Reply {

		private final int status;

		private final long fencingToken;

		private final long serverTimeMillis;

		Reply(int status, long fencingToken, long serverTimeMillis) {
			this.status = status;
			this.fencingToken = fencingToken;
			this.serverTimeMillis = serverTimeMillis;
		}

		/**
		 * Parse the single-bulk reply protocol ({@code <status> [fence] <sec> <micros>}).
		 * @param raw the decoded reply, or {@code null} when the script returned nil
		 * @return the parsed reply
		 */
		static Reply parse(String raw) {
			if (raw == null) {
				throw new EasyRedisLockException(LockErrorCode.LOCK_USAGE,
						"lock script returned an empty reply; check Redis version and script registry");
			}
			String[] parts = raw.split(FIELD_SEPARATOR);
			if (parts.length < 3) {
				throw new EasyRedisLockException(LockErrorCode.LOCK_USAGE, "malformed lock script reply: " + raw);
			}
			int status = Integer.parseInt(parts[0]);
			boolean hasFence = parts.length == 4;
			long fence = NO_FENCING;
			String seconds;
			String micros;
			if (hasFence) {
				if (!parts[1].isEmpty()) {
					fence = Long.parseLong(parts[1]);
				}
				seconds = parts[2];
				micros = parts[3];
			}
			else {
				seconds = parts[1];
				micros = parts[2];
			}
			long serverTimeMillis = Long.parseLong(seconds) * 1000L + Long.parseLong(micros) / 1000L;
			return new Reply(status, fence, serverTimeMillis);
		}

		int getStatus() {
			return this.status;
		}

		long getFencingToken() {
			return this.fencingToken;
		}

		long getServerTimeMillis() {
			return this.serverTimeMillis;
		}

	}

}

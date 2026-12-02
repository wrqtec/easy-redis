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

import io.github.easyredis.core.script.LuaScript;

/** Named, single-key rate-limit Lua scripts and their single-bulk reply protocol. */
final class RateLimitScripts {

	static final String TOKEN_BUCKET_SCRIPT = "easyredis.ratelimit.token-bucket";

	static final String SLIDING_WINDOW_SCRIPT = "easyredis.ratelimit.sliding-window";

	private static final String TOKEN_EXACT_GUARD = "if now > 9007199254740991 then return '3 0 0 0 0 0' end\n";

	private static final String WINDOW_EXACT_GUARD = "if now > 9007199254740991 then return '3 0 0 0 0 0 0' end\n";

	static final LuaScript TOKEN_BUCKET = LuaScript.of(TOKEN_BUCKET_SCRIPT, "local function idiv(n, d)\n"
			+ "  local q = math.floor(n / d)\n" + "  while q > 0 and q * d > n do q = q - 1 end\n"
			+ "  while q * d + d <= n do q = q + 1 end\n" + "  return q\n" + "end\n"
			+ "local function num(v) return string.format('%.0f', v) end\n" + "local t = redis.call('TIME')\n"
			+ "local now = t[1] * 1000000 + t[2]\n" + TOKEN_EXACT_GUARD + "local signature = ARGV[1]\n"
			+ "local capacity = tonumber(ARGV[2])\n" + "local rate = tonumber(ARGV[3])\n"
			+ "local period = tonumber(ARGV[4])\n" + "local cost = tonumber(ARGV[5])\n"
			+ "local ttl = tonumber(ARGV[6])\n"
			+ "local state = redis.call('HMGET', KEYS[1], 'signature', 'tokens', 'updated', 'remainder')\n"
			+ "local tokens = capacity\n" + "local updated = now\n" + "local remainder = 0\n" + "local rollback = 0\n"
			+ "if state[1] == signature and state[2] and state[3] and state[4] then\n"
			+ "  tokens = tonumber(state[2])\n" + "  updated = tonumber(state[3])\n"
			+ "  remainder = tonumber(state[4])\n" + "  if tokens > capacity then tokens = capacity end\n"
			+ "  local elapsed = now - updated\n" + "  if elapsed < 0 then\n" + "    rollback = 1\n"
			+ "    elapsed = 0\n" + "  else\n" + "    updated = now\n" + "    local deficit = capacity - tokens\n"
			+ "    if elapsed > 0 and deficit > 0 then\n" + "      local whole = idiv(elapsed, period)\n"
			+ "      local rem = elapsed - whole * period\n" + "      if whole > idiv(deficit, rate) then\n"
			+ "        tokens = capacity\n" + "        remainder = 0\n" + "      else\n"
			+ "        local numerator = rem * rate + remainder\n"
			+ "        local refill = whole * rate + idiv(numerator, period)\n"
			+ "        tokens = math.min(capacity, tokens + refill)\n" + "        remainder = numerator % period\n"
			+ "        if tokens == capacity then remainder = 0 end\n" + "      end\n"
			+ "    elseif deficit == 0 then\n" + "      remainder = 0\n" + "    end\n" + "  end\n" + "end\n"
			+ "local allowed = 0\n" + "if tokens >= cost then\n" + "  tokens = tokens - cost\n" + "  allowed = 1\n"
			+ "end\n"
			+ "redis.call('HSET', KEYS[1], 'signature', signature, 'tokens', tokens, 'updated', updated, 'remainder', remainder)\n"
			+ "redis.call('PEXPIRE', KEYS[1], ttl)\n"
			+ "return allowed .. ' ' .. num(tokens) .. ' ' .. num(remainder) .. ' ' .. rollback .. ' ' .. num(now) .. ' ' .. num(updated)");

	static final LuaScript SLIDING_WINDOW = LuaScript
		.of(SLIDING_WINDOW_SCRIPT, "local function num(v) return string.format('%.0f', v) end\n"
				+ "local t = redis.call('TIME')\n" + "local now = t[1] * 1000000 + t[2]\n" + WINDOW_EXACT_GUARD
				+ "local capacity = tonumber(ARGV[1])\n" + "local window = tonumber(ARGV[2])\n"
				+ "local cost = tonumber(ARGV[3])\n" + "local requestId = ARGV[4]\n" + "local ttl = tonumber(ARGV[5])\n"
				+ "local maxEntries = tonumber(ARGV[6])\n"
				+ "local latestRows = redis.call('ZRANGE', KEYS[1], -1, -1, 'WITHSCORES')\n" + "local previous = 0\n"
				+ "if latestRows[2] then previous = tonumber(latestRows[2]) end\n" + "local rollback = 0\n"
				+ "if previous > now then rollback = 1 end\n"
				+ "redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - window)\n"
				+ "local count = redis.call('ZCARD', KEYS[1])\n" + "local allowed = 0\n"
				+ "if count + cost <= capacity then\n" + "  if count + cost > maxEntries then\n"
				+ "    redis.call('PEXPIRE', KEYS[1], ttl)\n"
				+ "    return '2 ' .. num(math.max(0, capacity - count)) .. ' ' .. rollback .. ' ' .. num(now) .. ' 0 0 ' .. num(previous)\n"
				+ "  end\n" + "  for i = 1, cost do redis.call('ZADD', KEYS[1], now, requestId .. ':' .. i) end\n"
				+ "  count = count + cost\n" + "  allowed = 1\n" + "end\n" + "redis.call('PEXPIRE', KEYS[1], ttl)\n"
				+ "local remaining = math.max(0, capacity - count)\n" + "local retryScore = now\n"
				+ "if allowed == 0 then\n" + "  local index = count + cost - capacity - 1\n"
				+ "  local rows = redis.call('ZRANGE', KEYS[1], index, index, 'WITHSCORES')\n"
				+ "  retryScore = tonumber(rows[2])\n" + "end\n" + "local resetScore = -1\n" + "if count > 0 then\n"
				+ "  local rows = redis.call('ZRANGE', KEYS[1], -1, -1, 'WITHSCORES')\n"
				+ "  resetScore = tonumber(rows[2])\n" + "end\n"
				+ "return allowed .. ' ' .. num(remaining) .. ' ' .. rollback .. ' ' .. num(now) .. ' ' .. num(retryScore) .. ' ' .. num(resetScore) .. ' ' .. num(previous)");

	private RateLimitScripts() {
	}

	/** Parsed fixed-width reply; numeric syntax and required fields are validated. */
	static final class Reply {

		private final int status;

		private final long remainingUnits;

		private final long remainder;

		private final boolean rollback;

		private final long nowMicros;

		private final long retryBaseMicros;

		private final long resetBaseMicros;

		private final long previousMicros;

		Reply(int status, long remainingUnits, long remainder, boolean rollback, long nowMicros, long retryBaseMicros,
				long resetBaseMicros, long previousMicros) {
			this.status = status;
			this.remainingUnits = remainingUnits;
			this.remainder = remainder;
			this.rollback = rollback;
			this.nowMicros = nowMicros;
			this.retryBaseMicros = retryBaseMicros;
			this.resetBaseMicros = resetBaseMicros;
			this.previousMicros = previousMicros;
		}

		static Reply token(String raw) {
			String[] p = split(raw, 6);
			return new Reply((int) number(p[0], raw), number(p[1], raw), number(p[2], raw), number(p[3], raw) == 1,
					number(p[4], raw), 0L, 0L, number(p[5], raw));
		}

		static Reply window(String raw) {
			String[] p = split(raw, 7);
			return new Reply((int) number(p[0], raw), number(p[1], raw), 0L, number(p[2], raw) == 1, number(p[3], raw),
					number(p[4], raw), number(p[5], raw), number(p[6], raw));
		}

		private static String[] split(String raw, int expected) {
			if (raw == null) {
				throw new EasyRedisRateLimitException(RateLimitErrorCode.RATE_LIMIT_SCRIPT,
						"rate-limit script returned an empty reply");
			}
			String[] parts = raw.trim().split(" ");
			if (parts.length != expected) {
				throw new EasyRedisRateLimitException(RateLimitErrorCode.RATE_LIMIT_SCRIPT,
						"malformed rate-limit script reply");
			}
			return parts;
		}

		private static long number(String value, String raw) {
			try {
				return Long.parseLong(value);
			}
			catch (NumberFormatException ex) {
				throw new EasyRedisRateLimitException(RateLimitErrorCode.RATE_LIMIT_SCRIPT,
						"non-numeric rate-limit script reply", ex);
			}
		}

		int getStatus() {
			return this.status;
		}

		long getRemainingUnits() {
			return this.remainingUnits;
		}

		long getRemainder() {
			return this.remainder;
		}

		boolean isRollback() {
			return this.rollback;
		}

		long getNowMicros() {
			return this.nowMicros;
		}

		long getRetryBaseMicros() {
			return this.retryBaseMicros;
		}

		long getResetBaseMicros() {
			return this.resetBaseMicros;
		}

		long getPreviousMicros() {
			return this.previousMicros;
		}

	}

}

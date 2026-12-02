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
package io.github.easyredis.idempotency;

import java.time.Instant;

import io.github.easyredis.core.script.LuaScript;

/** Named two-key idempotency scripts and their fixed-width bulk reply protocol. */
final class IdempotencyScripts {

	static final String ACQUIRE_SCRIPT = "easyredis.idempotency.acquire";

	static final String COMPLETE_SCRIPT = "easyredis.idempotency.complete";

	static final String RESULT_SCRIPT = "easyredis.idempotency.result";

	static final String RELEASE_SCRIPT = "easyredis.idempotency.release";

	static final String RECONCILE_SCRIPT = "easyredis.idempotency.reconcile";

	private static final String MAX_EXACT = "9007199254740991";

	private static final String HELPERS = "local MAX_EXACT = " + MAX_EXACT + "\n" + "local function millis()\n"
			+ "  local t = redis.call('TIME')\n" + "  return t[1] * 1000 + math.floor(t[2] / 1000)\n" + "end\n"
			+ "local function reply(code, state, values)\n"
			+ "  return table.concat({code, state, values[1] or '-', values[2] or 0, values[3] or '-',"
			+ " values[4] or 0, values[5] or 0}, ' ')\n" + "end\n" + "local function values()\n"
			+ "  return redis.call('HMGET', KEYS[1], 'owner', 'generation', 'fingerprint',"
			+ " 'processingUntil', 'updated')\n" + "end\n";

	static final LuaScript ACQUIRE = LuaScript.of(ACQUIRE_SCRIPT, HELPERS
			+ "local mode, owner, generation, fingerprint = ARGV[1], ARGV[2], ARGV[3], ARGV[4]\n"
			+ "local budget, retention = tonumber(ARGV[5]), tonumber(ARGV[6])\n" + "local now = millis()\n"
			+ "if mode == 'acquire' and (not budget or not retention or budget <= 0 or retention < budget"
			+ " or retention > MAX_EXACT or now > MAX_EXACT - budget) then return '8 INVALID - 0 - 0 0' end\n"
			+ "if redis.call('EXISTS', KEYS[1]) == 0 then\n"
			+ "  if mode == 'inspect' then return '7 EMPTY - 0 - 0 0' end\n" + "  redis.call('DEL', KEYS[2])\n"
			+ "  redis.call('HSET', KEYS[1], 'state', 'PROCESSING', 'owner', owner, 'generation', generation,"
			+ " 'fingerprint', fingerprint, 'processingUntil', now + budget, 'retention', retention, 'updated', now)\n"
			+ "  redis.call('PEXPIRE', KEYS[1], retention)\n"
			+ "  return reply(0, 'PROCESSING', {owner, generation, fingerprint, now + budget, now})\n" + "end\n"
			+ "local current = redis.call('HGET', KEYS[1], 'state')\n" + "local v = values()\n"
			+ "if mode == 'acquire' and redis.call('HGET', KEYS[1], 'fingerprint') ~= fingerprint then\n"
			+ "  return reply(5, current, v)\n" + "end\n" + "if current == 'PROCESSING' then\n"
			+ "  if tonumber(v[4]) <= now then\n"
			+ "    redis.call('HSET', KEYS[1], 'state', 'EXPIRED_UNKNOWN', 'updated', now)\n"
			+ "    redis.call('PEXPIRE', KEYS[1], redis.call('HGET', KEYS[1], 'retention'))\n"
			+ "    return reply(4, 'EXPIRED_UNKNOWN', {v[1], v[2], v[3], v[4], now})\n" + "  end\n"
			+ "  return reply(1, current, v)\n" + "end\n"
			+ "if current == 'SUCCESS_WITH_RESULT' and redis.call('EXISTS', KEYS[2]) == 0 then\n"
			+ "  redis.call('HSET', KEYS[1], 'state', 'SUCCESS_WITHOUT_RESULT', 'updated', now)\n"
			+ "  return reply(3, 'SUCCESS_WITHOUT_RESULT', {v[1], v[2], v[3], v[4], now})\n" + "end\n"
			+ "if current == 'SUCCESS_WITH_RESULT' then return reply(2, current, v) end\n"
			+ "if current == 'SUCCESS_WITHOUT_RESULT' then return reply(3, current, v) end\n"
			+ "if current == 'EXPIRED_UNKNOWN' then return reply(4, current, v) end\n"
			+ "return redis.error_reply('unsupported idempotency state')");

	static final LuaScript COMPLETE = LuaScript.of(COMPLETE_SCRIPT, HELPERS
			+ "local owner, generation, fingerprint = ARGV[1], ARGV[2], ARGV[3]\n"
			+ "local withResult, serializer, payload = ARGV[4], ARGV[5], ARGV[6]\n"
			+ "local resultTtl = tonumber(ARGV[7])\n" + "local now = millis()\n"
			+ "if withResult == '1' and (not resultTtl or resultTtl <= 0 or resultTtl > MAX_EXACT) then"
			+ " return '8 INVALID - 0 - 0 0' end\n"
			+ "if redis.call('EXISTS', KEYS[1]) == 0 then return '6 MISSING - 0 - 0 0' end\n" + "local v = values()\n"
			+ "local current = redis.call('HGET', KEYS[1], 'state')\n"
			+ "local target = withResult == '1' and 'SUCCESS_WITH_RESULT' or 'SUCCESS_WITHOUT_RESULT'\n"
			+ "if v[1] ~= owner or v[2] ~= generation or v[3] ~= fingerprint then return reply(5, current, v) end\n"
			+ "if current == 'SUCCESS_WITH_RESULT' and redis.call('EXISTS', KEYS[2]) == 1 then return reply(2, current, v) end\n"
			+ "if current == 'SUCCESS_WITH_RESULT' then\n"
			+ "  redis.call('HSET', KEYS[1], 'state', 'SUCCESS_WITHOUT_RESULT', 'updated', now)\n"
			+ "  return reply(3, 'SUCCESS_WITHOUT_RESULT', {v[1], v[2], v[3], v[4], now})\n" + "end\n"
			+ "if current == 'SUCCESS_WITHOUT_RESULT' then return reply(3, current, v) end\n"
			+ "if current ~= 'PROCESSING' then return reply(5, current, v) end\n" + "if withResult == '1' then\n"
			+ "  redis.call('HSET', KEYS[2], 'serializer', serializer, 'payload', payload)\n"
			+ "  redis.call('PEXPIRE', KEYS[2], resultTtl)\n" + "else\n" + "  redis.call('DEL', KEYS[2])\n" + "end\n"
			+ "redis.call('HSET', KEYS[1], 'state', target, 'processingUntil', 0, 'updated', now)\n"
			+ "redis.call('PEXPIRE', KEYS[1], redis.call('HGET', KEYS[1], 'retention'))\n" + "v[4] = 0\n"
			+ "v[5] = now\n" + "return reply(withResult == '1' and 2 or 3, target, v)");

	static final LuaScript RESULT = LuaScript.of(RESULT_SCRIPT, HELPERS + "local now = millis()\n"
			+ "if redis.call('EXISTS', KEYS[1]) == 0 then return '0 - -' end\n"
			+ "local current = redis.call('HGET', KEYS[1], 'state')\n" + "if current == 'PROCESSING' then\n"
			+ "  local deadline = redis.call('HGET', KEYS[1], 'processingUntil')\n"
			+ "  if tonumber(deadline) <= now then\n"
			+ "    redis.call('HSET', KEYS[1], 'state', 'EXPIRED_UNKNOWN', 'updated', now)\n"
			+ "    redis.call('PEXPIRE', KEYS[1], redis.call('HGET', KEYS[1], 'retention'))\n" + "    return '4 - -'\n"
			+ "  end\n" + "  return '1 - -'\n" + "end\n" + "if current == 'EXPIRED_UNKNOWN' then return '4 - -' end\n"
			+ "if current == 'SUCCESS_WITHOUT_RESULT' then return '2 - -' end\n"
			+ "if current == 'SUCCESS_WITH_RESULT' and redis.call('EXISTS', KEYS[2]) == 0 then\n"
			+ "  redis.call('HSET', KEYS[1], 'state', 'SUCCESS_WITHOUT_RESULT', 'updated', now)\n"
			+ "  return '2 - -'\n" + "end\n" + "if current == 'SUCCESS_WITH_RESULT' then\n"
			+ "  local result = redis.call('HMGET', KEYS[2], 'serializer', 'payload')\n"
			+ "  if not result[1] or not result[2] then return redis.error_reply('corrupt idempotency result') end\n"
			+ "  return '3 ' .. result[1] .. ' ' .. result[2]\n" + "end\n"
			+ "return redis.error_reply('unsupported idempotency state')");

	static final LuaScript RELEASE = LuaScript
		.of(RELEASE_SCRIPT, "local owner, generation, fingerprint = ARGV[1], ARGV[2], ARGV[3]\n"
				+ "if redis.call('EXISTS', KEYS[1]) == 0 then return '0' end\n"
				+ "local current = redis.call('HGET', KEYS[1], 'state')\n"
				+ "local ownerMatches = redis.call('HGET', KEYS[1], 'owner') == owner\n"
				+ "local generationMatches = redis.call('HGET', KEYS[1], 'generation') == generation\n"
				+ "local fingerprintMatches = redis.call('HGET', KEYS[1], 'fingerprint') == fingerprint\n"
				+ "if current ~= 'PROCESSING' or not ownerMatches or not generationMatches or not fingerprintMatches then"
				+ " return '0' end\n" + "redis.call('DEL', KEYS[2], KEYS[1])\n" + "return '1'");

	static final LuaScript RECONCILE = LuaScript
		.of(RECONCILE_SCRIPT, "local action, owner, generation, fingerprint = ARGV[1], ARGV[2], ARGV[3], ARGV[4]\n"
				+ "if redis.call('EXISTS', KEYS[1]) == 0 then return '0' end\n"
				+ "local v = redis.call('HMGET', KEYS[1], 'state', 'owner', 'generation', 'fingerprint')\n"
				+ "if v[1] ~= 'EXPIRED_UNKNOWN' or v[2] ~= owner or v[3] ~= generation or v[4] ~= fingerprint then"
				+ " return '0' end\n" + "if action == 'success' then\n" + "  local t = redis.call('TIME')\n"
				+ "  local now = t[1] * 1000 + math.floor(t[2] / 1000)\n" + "  redis.call('DEL', KEYS[2])\n"
				+ "  redis.call('HSET', KEYS[1], 'state', 'SUCCESS_WITHOUT_RESULT', 'processingUntil', 0, 'updated', now)\n"
				+ "  redis.call('PEXPIRE', KEYS[1], redis.call('HGET', KEYS[1], 'retention'))\n" + "  return '1'\n"
				+ "end\n" + "if action == 'discard' then redis.call('DEL', KEYS[2], KEYS[1]) return '1' end\n"
				+ "return redis.error_reply('unsupported reconciliation action')");

	/** Strict result-script reply; payload remains Base64 until the store decodes it. */
	static final class ResultReply {

		private final int code;

		private final String serializerId;

		private final String payload;

		private ResultReply(int code, String serializerId, String payload) {
			this.code = code;
			this.serializerId = serializerId;
			this.payload = payload;
		}

		static ResultReply parse(String raw) {
			if (raw == null) {
				throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
						"idempotency result script returned null");
			}
			String[] parts = raw.split(" ", -1);
			if (parts.length != 3) {
				throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
						"idempotency result script returned malformed reply");
			}
			try {
				int code = Integer.parseInt(parts[0]);
				if (code < 0 || code > 4 || (code == 3 && ("-".equals(parts[1]) || "-".equals(parts[2])))) {
					throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
							"idempotency result script returned unsupported reply");
				}
				return new ResultReply(code, parts[1], parts[2]);
			}
			catch (NumberFormatException ex) {
				throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
						"idempotency result script returned malformed status", ex);
			}
		}

		int code() {
			return this.code;
		}

		String serializerId() {
			return this.serializerId;
		}

		String payload() {
			return this.payload;
		}

	}

	private IdempotencyScripts() {
	}

	/** Parsed script reply with strict numeric and state validation. */
	static final class Reply {

		static final int ACQUIRED = 0;

		static final int PROCESSING = 1;

		static final int WITH_RESULT = 2;

		static final int WITHOUT_RESULT = 3;

		static final int UNKNOWN = 4;

		static final int CONFLICT = 5;

		static final int MISSING = 6;

		static final int EMPTY = 7;

		static final int INVALID = 8;

		private final int code;

		private final String state;

		private final String owner;

		private final long generation;

		private final String fingerprint;

		private final long processingUntil;

		private final long updated;

		private Reply(int code, String state, String owner, long generation, String fingerprint, long processingUntil,
				long updated) {
			this.code = code;
			this.state = state;
			this.owner = owner;
			this.generation = generation;
			this.fingerprint = fingerprint;
			this.processingUntil = processingUntil;
			this.updated = updated;
		}

		static Reply parse(String raw) {
			if (raw == null) {
				throw malformed("null");
			}
			String[] parts = raw.split(" ", -1);
			if (parts.length != 7) {
				throw malformed(raw);
			}
			try {
				int code = Integer.parseInt(parts[0]);
				long generation = Long.parseLong(parts[3]);
				long processingUntil = Long.parseLong(parts[5]);
				long updated = Long.parseLong(parts[6]);
				if (code < 0 || code > 8 || generation < 0 || processingUntil < 0 || updated < 0) {
					throw malformed(raw);
				}
				return new Reply(code, parts[1], parts[2], generation, parts[4], processingUntil, updated);
			}
			catch (NumberFormatException ex) {
				throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
						"idempotency script returned malformed numeric reply", ex);
			}
		}

		int code() {
			return this.code;
		}

		IdempotencyRecord record(String key) {
			try {
				IdempotencyState recordState = IdempotencyState.valueOf(this.state);
				if (this.generation <= 0 || "-".equals(this.owner) || "-".equals(this.fingerprint)) {
					throw malformed(this.state);
				}
				Instant until = this.processingUntil == 0 ? null : Instant.ofEpochMilli(this.processingUntil);
				return new IdempotencyRecord(key, recordState, this.owner, this.generation,
						IdempotencyFingerprint.of(this.fingerprint), until, Instant.ofEpochMilli(this.updated));
			}
			catch (RuntimeException ex) {
				if (ex instanceof EasyRedisIdempotencyException
						&& ((EasyRedisIdempotencyException) ex).getErrorCode() == IdempotencyErrorCode.STATE_SCRIPT) {
					throw ex;
				}
				throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
						"idempotency script returned malformed record", ex);
			}
		}

		private static EasyRedisIdempotencyException malformed(String raw) {
			return new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
					"idempotency script returned an unsupported reply");
		}

	}

}

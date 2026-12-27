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

import io.github.easyredis.core.script.LuaScript;

/** Atomic Bloom state, bitmap and rebuild scripts. */
final class BloomScripts {

	static final String ENSURE_SCRIPT = "easyredis.bloom.ensure";

	static final String ADD_SCRIPT = "easyredis.bloom.add";

	static final String CONTAINS_SCRIPT = "easyredis.bloom.contains";

	static final String COUNT_SCRIPT = "easyredis.bloom.count";

	static final String CLEAR_SCRIPT = "easyredis.bloom.clear";

	static final String CURRENT_SCRIPT = "easyredis.bloom.current";

	static final String BEGIN_SCRIPT = "easyredis.bloom.begin";

	static final String DUAL_SCRIPT = "easyredis.bloom.dual";

	static final String BACKFILL_SCRIPT = "easyredis.bloom.backfill";

	static final String READY_SCRIPT = "easyredis.bloom.ready";

	static final String PREPARE_SWITCH_SCRIPT = "easyredis.bloom.prepare-switch";

	static final String SWITCH_SCRIPT = "easyredis.bloom.switch";

	static final String FINISH_SCRIPT = "easyredis.bloom.finish";

	static final String ABORT_SCRIPT = "easyredis.bloom.abort";

	private static final String VALID_ACTIVE = "local function validActive()\n"
			+ "  return redis.call('HGET', KEYS[1], 'expectedInsertions') == ARGV[1]"
			+ " and redis.call('HGET', KEYS[1], 'falsePositiveProbability') == ARGV[2]"
			+ " and redis.call('HGET', KEYS[1], 'numBits') == ARGV[3]"
			+ " and redis.call('HGET', KEYS[1], 'numHashFunctions') == ARGV[4]"
			+ " and redis.call('HGET', KEYS[1], 'generation') == ARGV[5]"
			+ " and redis.call('HGET', KEYS[1], 'hashAlgorithm') == 'SHA-256'"
			+ " and redis.call('HGET', KEYS[1], 'hashVersion') == '1'\n" + "end\n";

	private static final String HELPERS = VALID_ACTIVE + "local function state()\n"
			+ "  return redis.call('HGET', KEYS[1], 'state') or 'ACTIVE'\n" + "end\n" + "local function activeRole()\n"
			+ "  return redis.call('HGET', KEYS[1], 'bitmapRole') or 'base'\n" + "end\n"
			+ "local function activeKey()\n"
			+ "  if activeRole() == 'candidate' then return KEYS[4] else return KEYS[2] end\n" + "end\n"
			+ "local function inactiveKey()\n"
			+ "  if activeRole() == 'candidate' then return KEYS[2] else return KEYS[4] end\n" + "end\n"
			+ "local function dual(value)\n"
			+ "  return value == 'DUAL_WRITING' or value == 'CANDIDATE_READY' or value == 'SWITCHING'\n" + "end\n"
			+ "local function candidateValid()\n" + "  return redis.call('EXISTS', KEYS[3]) == 1"
			+ " and redis.call('HGET', KEYS[3], 'hashAlgorithm') == 'SHA-256'"
			+ " and redis.call('HGET', KEYS[3], 'hashVersion') == '1'"
			+ " and tonumber(redis.call('HGET', KEYS[3], 'generation'))"
			+ " == tonumber(redis.call('HGET', KEYS[1], 'generation')) + 1\n" + "end\n"
			+ "local function allBits(key, first, count)\n" + "  for index = first, first + count - 1 do\n"
			+ "    if redis.call('GETBIT', key, ARGV[index]) == 0 then return false end\n" + "  end\n"
			+ "  return true\n" + "end\n" + "local function writeBits(key, first, count)\n" + "  local changed = 0\n"
			+ "  for index = first, first + count - 1 do\n"
			+ "    if redis.call('SETBIT', key, ARGV[index], 1) == 0 then changed = changed + 1 end\n" + "  end\n"
			+ "  return changed\n" + "end\n";

	static final LuaScript ENSURE = LuaScript.of(ENSURE_SCRIPT, VALID_ACTIVE
			+ "if redis.call('EXISTS', KEYS[1]) == 1 then\n" + "  if validActive() then return '1' end\n"
			+ "  return '2'\n" + "end\n"
			+ "if redis.call('EXISTS', KEYS[2]) == 1 or redis.call('EXISTS', KEYS[4]) == 1 then return '3' end\n"
			+ "redis.call('HSET', KEYS[1], 'expectedInsertions', ARGV[1], 'falsePositiveProbability', ARGV[2],"
			+ " 'numBits', ARGV[3], 'numHashFunctions', ARGV[4], 'generation', ARGV[5],"
			+ " 'hashAlgorithm', 'SHA-256', 'hashVersion', '1', 'insertions', 0, 'state', 'ACTIVE', 'bitmapRole', 'base')\n"
			+ "return '0'");

	static final LuaScript ADD = LuaScript.of(ADD_SCRIPT, HELPERS + "if not validActive() then return '4' end\n"
			+ "local currentState = state()\n" + "local activeK = tonumber(ARGV[4])\n" + "if dual(currentState) then\n"
			+ "  if not candidateValid() then return '2' end\n"
			+ "  local candidateK = tonumber(redis.call('HGET', KEYS[3], 'numHashFunctions'))\n"
			+ "  if #ARGV ~= 5 + activeK + candidateK then return '3' end\n"
			+ "  local changed = writeBits(activeKey(), 6, activeK)\n"
			+ "  if changed > 0 then redis.call('HINCRBY', KEYS[1], 'insertions', changed) end\n"
			+ "  local candidateChanged = writeBits(inactiveKey(), 6 + activeK, candidateK)\n"
			+ "  if candidateChanged > 0 then redis.call('HINCRBY', KEYS[3], 'insertions', candidateChanged) end\n"
			+ "  return tostring(changed) .. ' ' .. redis.call('HGET', KEYS[1], 'insertions')\n" + "end\n"
			+ "local changed = writeBits(activeKey(), 6, activeK)\n"
			+ "if changed > 0 then redis.call('HINCRBY', KEYS[1], 'insertions', changed) end\n"
			+ "return tostring(changed) .. ' ' .. redis.call('HGET', KEYS[1], 'insertions')");

	static final LuaScript CONTAINS = LuaScript.of(CONTAINS_SCRIPT,
			HELPERS + "if not validActive() then return '4' end\n" + "local currentState = state()\n"
					+ "local activeK = tonumber(ARGV[4])\n" + "if dual(currentState) then\n"
					+ "  if not candidateValid() then return '2' end\n"
					+ "  local candidateK = tonumber(redis.call('HGET', KEYS[3], 'numHashFunctions'))\n"
					+ "  if #ARGV ~= 5 + activeK + candidateK then return '3' end\n"
					+ "  if allBits(activeKey(), 6, activeK) then return '1' end\n"
					+ "  if allBits(inactiveKey(), 6 + activeK, candidateK) then return '1' end\n" + "  return '0'\n"
					+ "end\n" + "if allBits(activeKey(), 6, activeK) then return '1' else return '0' end");

	static final LuaScript COUNT = LuaScript.of(COUNT_SCRIPT,
			VALID_ACTIVE + "if not validActive() then return '4' end\n"
					+ "return 'OK ' .. (redis.call('HGET', KEYS[1], 'insertions') or '0')");

	static final LuaScript CLEAR = LuaScript.of(CLEAR_SCRIPT,
			HELPERS + "if not validActive() then return '4' end\n" + "if state() ~= 'ACTIVE' then return '5' end\n"
					+ "redis.call('DEL', activeKey())\n" + "redis.call('HSET', KEYS[1], 'insertions', 0)\n"
					+ "return '1'");

	static final LuaScript CURRENT = LuaScript
		.of(CURRENT_SCRIPT, "local role = redis.call('HGET', KEYS[1], 'bitmapRole') or 'base'\n"
				+ "local currentState = redis.call('HGET', KEYS[1], 'state') or 'ACTIVE'\n"
				+ "local values = redis.call('HMGET', KEYS[1], 'expectedInsertions', 'falsePositiveProbability', 'numBits',"
				+ " 'numHashFunctions', 'generation', 'insertions')\n"
				+ "local candidate = redis.call('HMGET', KEYS[3], 'expectedInsertions', 'falsePositiveProbability', 'numBits',"
				+ " 'numHashFunctions', 'generation', 'insertions')\n"
				+ "for index = 1, 6 do if values[index] == false then values[index] = '-' end\n"
				+ "  if candidate[index] == false then candidate[index] = '-' end end\n"
				+ "return table.concat({values[1], values[2], values[3], values[4], values[5], role, currentState, values[6],"
				+ " candidate[1], candidate[2], candidate[3], candidate[4], candidate[5], candidate[6]}, ' ')");

	static final LuaScript BEGIN = LuaScript
		.of(BEGIN_SCRIPT, "local currentState = redis.call('HGET', KEYS[1], 'state') or 'ACTIVE'\n"
				+ "local activeBits = tonumber(redis.call('HGET', KEYS[1], 'numBits'))\n"
				+ "local targetBits = tonumber(ARGV[3])\n" + "local maxBytes = tonumber(ARGV[5])\n"
				+ "if not maxBytes or maxBytes <= 0 or math.floor((activeBits + targetBits + 7) / 8) > maxBytes then return '7' end\n"
				+ "local generation = tonumber(redis.call('HGET', KEYS[1], 'generation')) + 1\n"
				+ "if currentState == 'BUILDING' then\n"
				+ "  if redis.call('HGET', KEYS[3], 'expectedInsertions') == ARGV[1]"
				+ " and redis.call('HGET', KEYS[3], 'falsePositiveProbability') == ARGV[2]"
				+ " and redis.call('HGET', KEYS[3], 'numBits') == ARGV[3]"
				+ " and redis.call('HGET', KEYS[3], 'numHashFunctions') == ARGV[4]"
				+ " and tonumber(redis.call('HGET', KEYS[3], 'generation')) == generation then return '0' end\n"
				+ "  return '6'\n" + "end\n" + "if currentState ~= 'ACTIVE' then return '6' end\n"
				+ "local role = redis.call('HGET', KEYS[1], 'bitmapRole') or 'base'\n"
				+ "local inactive = role == 'candidate' and KEYS[2] or KEYS[4]\n"
				+ "if redis.call('EXISTS', inactive) == 1 then return '3' end\n"
				+ "redis.call('HSET', KEYS[3], 'expectedInsertions', ARGV[1], 'falsePositiveProbability', ARGV[2],"
				+ " 'numBits', ARGV[3], 'numHashFunctions', ARGV[4], 'generation', generation,"
				+ " 'hashAlgorithm', 'SHA-256', 'hashVersion', '1', 'insertions', 0)\n"
				+ "redis.call('HSET', KEYS[1], 'state', 'BUILDING')\n" + "return '0'");

	static final LuaScript DUAL = LuaScript.of(DUAL_SCRIPT, HELPERS + "local currentState = state()\n"
			+ "if (currentState ~= 'BUILDING' and currentState ~= 'DUAL_WRITING') or not candidateValid() then return '6' end\n"
			+ "redis.call('HSET', KEYS[1], 'state', 'DUAL_WRITING')\n" + "return '0'");

	static final LuaScript BACKFILL = LuaScript.of(BACKFILL_SCRIPT,
			"if redis.call('HGET', KEYS[1], 'state') ~= 'DUAL_WRITING' then return '6' end\n"
					+ "if redis.call('HGET', KEYS[3], 'expectedInsertions') ~= ARGV[1]"
					+ " or redis.call('HGET', KEYS[3], 'falsePositiveProbability') ~= ARGV[2]"
					+ " or redis.call('HGET', KEYS[3], 'numBits') ~= ARGV[3]"
					+ " or redis.call('HGET', KEYS[3], 'numHashFunctions') ~= ARGV[4]"
					+ " or redis.call('HGET', KEYS[3], 'generation') ~= ARGV[5] then return '2' end\n"
					+ "local role = redis.call('HGET', KEYS[1], 'bitmapRole') or 'base'\n"
					+ "local candidate = role == 'candidate' and KEYS[2] or KEYS[4]\n" + "local changed = 0\n"
					+ "for index = 6, 5 + tonumber(ARGV[4]) do\n"
					+ "  if redis.call('SETBIT', candidate, ARGV[index], 1) == 0 then changed = changed + 1 end\n"
					+ "end\n" + "if changed > 0 then redis.call('HINCRBY', KEYS[3], 'insertions', changed) end\n"
					+ "return tostring(changed) .. ' ' .. redis.call('HGET', KEYS[3], 'insertions')");

	static final LuaScript READY = LuaScript.of(READY_SCRIPT,
			"local currentState = redis.call('HGET', KEYS[1], 'state')\n"
					+ "if currentState ~= 'DUAL_WRITING' and currentState ~= 'CANDIDATE_READY' then return '6' end\n"
					+ "redis.call('HSET', KEYS[1], 'state', 'CANDIDATE_READY')\n" + "return '0'");

	static final LuaScript PREPARE_SWITCH = LuaScript.of(PREPARE_SWITCH_SCRIPT,
			"local currentState = redis.call('HGET', KEYS[1], 'state')\n"
					+ "if currentState ~= 'CANDIDATE_READY' and currentState ~= 'SWITCHING' then return '6' end\n"
					+ "redis.call('HSET', KEYS[1], 'state', 'SWITCHING')\n" + "return '0'");

	static final LuaScript SWITCH = LuaScript
		.of(SWITCH_SCRIPT, "local currentState = redis.call('HGET', KEYS[1], 'state')\n"
				+ "if currentState == 'RETIRING' then return '0' end\n"
				+ "if currentState ~= 'SWITCHING' then return '6' end\n"
				+ "local activeGeneration = tonumber(redis.call('HGET', KEYS[1], 'generation'))\n"
				+ "if tonumber(redis.call('HGET', KEYS[3], 'generation')) ~= activeGeneration + 1 then return '2' end\n"
				+ "local grace = tonumber(ARGV[1])\n" + "if not grace or grace <= 0 then return '7' end\n"
				+ "local time = redis.call('TIME')\n" + "local now = time[1] * 1000 + math.floor(time[2] / 1000)\n"
				+ "local role = redis.call('HGET', KEYS[1], 'bitmapRole') or 'base'\n"
				+ "local nextRole = role == 'candidate' and 'base' or 'candidate'\n"
				+ "local candidate = redis.call('HMGET', KEYS[3], 'expectedInsertions', 'falsePositiveProbability', 'numBits',"
				+ " 'numHashFunctions', 'generation', 'insertions')\n"
				+ "redis.call('HSET', KEYS[1], 'expectedInsertions', candidate[1], 'falsePositiveProbability', candidate[2],"
				+ " 'numBits', candidate[3], 'numHashFunctions', candidate[4], 'generation', candidate[5],"
				+ " 'insertions', candidate[6], 'bitmapRole', nextRole, 'state', 'RETIRING', 'retireAt', now + grace)\n"
				+ "return '0'");

	static final LuaScript FINISH = LuaScript.of(FINISH_SCRIPT,
			"local currentState = redis.call('HGET', KEYS[1], 'state') or 'ACTIVE'\n"
					+ "if currentState == 'ACTIVE' then return '0' end\n"
					+ "if currentState ~= 'RETIRING' then return '6' end\n" + "local time = redis.call('TIME')\n"
					+ "local now = time[1] * 1000 + math.floor(time[2] / 1000)\n"
					+ "local remaining = tonumber(redis.call('HGET', KEYS[1], 'retireAt')) - now\n"
					+ "if remaining > 0 then return 'WAIT ' .. remaining end\n"
					+ "local role = redis.call('HGET', KEYS[1], 'bitmapRole') or 'base'\n"
					+ "local inactive = role == 'candidate' and KEYS[2] or KEYS[4]\n" + "redis.call('DEL', inactive)\n"
					+ "redis.call('DEL', KEYS[3])\n" + "redis.call('HSET', KEYS[1], 'state', 'ACTIVE')\n"
					+ "redis.call('HDEL', KEYS[1], 'retireAt')\n" + "return '0'");

	static final LuaScript ABORT = LuaScript.of(ABORT_SCRIPT,
			"local currentState = redis.call('HGET', KEYS[1], 'state') or 'ACTIVE'\n"
					+ "if currentState == 'ACTIVE' then return '0' end\n"
					+ "if currentState == 'RETIRING' then return '6' end\n"
					+ "local role = redis.call('HGET', KEYS[1], 'bitmapRole') or 'base'\n"
					+ "local inactive = role == 'candidate' and KEYS[2] or KEYS[4]\n" + "redis.call('DEL', inactive)\n"
					+ "redis.call('DEL', KEYS[3])\n" + "redis.call('HSET', KEYS[1], 'state', 'ACTIVE')\n"
					+ "return '0'");

	private BloomScripts() {
	}

}

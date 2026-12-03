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

import io.github.easyredis.core.script.LuaScript;

/** Versioned cache envelope scripts. */
final class CacheScripts {

	static final String GET = "easyredis.cache.get";

	static final String PUT = "easyredis.cache.put";

	static final String VERSION = "easyredis.cache.version";

	static final LuaScript GET_SCRIPT = LuaScript.of(GET,
			"local value = redis.call('HMGET', KEYS[1], 'version', 'kind', 'ttlNanos', 'serializer', 'payload')\n"
					+ "if not value[1] then return '-' end\n"
					+ "return table.concat({value[1], value[2], value[3], value[4], value[5]}, ' ')");

	static final LuaScript PUT_SCRIPT = LuaScript.of(PUT,
			"local current = tonumber(redis.call('GET', KEYS[2]) or '0')\n" + "local baseline = tonumber(ARGV[6])\n"
					+ "if current > baseline then return 'SKIPPED ' .. current end\n"
					+ "local version = redis.call('INCR', KEYS[2])\n"
					+ "redis.call('HSET', KEYS[1], 'version', version, 'kind', ARGV[1], 'ttlNanos', ARGV[2],"
					+ " 'serializer', ARGV[3], 'payload', ARGV[4])\n" + "redis.call('PEXPIRE', KEYS[1], ARGV[5])\n"
					+ "return tostring(version)");

	static final LuaScript VERSION_SCRIPT = LuaScript.of(VERSION, "return tostring(redis.call('GET', KEYS[1]) or '0')");

	private CacheScripts() {
	}

}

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
package io.github.easyredis.core.ops;

import java.util.List;

import io.github.easyredis.core.exception.ArbitraryEvalDisabledException;
import io.github.easyredis.core.exception.ScriptNotRegisteredException;
import io.github.easyredis.core.script.LuaScript;
import io.github.easyredis.core.script.ScriptManager;

/**
 * Synchronous Lua scripting operations. Scripts run by name from the instance
 * {@link ScriptManager} via {@code EVALSHA}; on a {@code NOSCRIPT} reply the script is
 * loaded on the current node and the {@code EVALSHA} is retried once on the same
 * connection, which keeps script-cache misses node-local. All {@code KEYS} of one call
 * must hash to the same slot in cluster mode — scripts are never split or retried.
 *
 * @since 1.0.0
 */
public interface ScriptOps {

	/**
	 * Register a reviewed script. Idempotent for an identical {@code (name, source)}
	 * pair; re-registering a name with different source fails fast.
	 * @param script the script
	 */
	void register(LuaScript script);

	/**
	 * Execute a registered script and decode the reply with the configured serializer.
	 * @param <T> the result type
	 * @param name the registered script name
	 * @param keys the {@code KEYS} arguments (logical keys, encoded via the instance
	 * {@code KeyCodec}); must be same-slot in cluster mode
	 * @param args the {@code ARGV} arguments (serialized like values)
	 * @param resultType the expected result type
	 * @return the decoded result, or {@code null} for a nil reply
	 * @throws ScriptNotRegisteredException when the name is unknown
	 */
	<T> T execute(String name, List<String> keys, List<Object> args, Class<T> resultType);

	/**
	 * Execute a registered script without applying the business-value serializer. Raw
	 * {@code ARGV} values must be {@code byte[]}, {@link String}, {@link Number},
	 * {@link Boolean} or {@link Character}; strings and scalars use their UTF-8 textual
	 * representation and byte arrays are copied. Other objects and null arguments fail
	 * before dispatch.
	 * @param name the registered script name
	 * @param keys the {@code KEYS} arguments
	 * @param args the raw {@code ARGV} arguments
	 * @return the raw reply, or {@code null} for a nil reply
	 */
	byte[] executeRaw(String name, List<String> keys, List<Object> args);

	/**
	 * Execute inline Lua source. Disabled by default; requires
	 * {@code ScriptingSettings#isAllowArbitraryEval()}.
	 * @param <T> the result type
	 * @param source the Lua source
	 * @param keys the {@code KEYS} arguments
	 * @param args the {@code ARGV} arguments
	 * @param resultType the expected result type
	 * @return the decoded result
	 * @throws ArbitraryEvalDisabledException when arbitrary eval is disabled
	 */
	<T> T eval(String source, List<String> keys, List<Object> args, Class<T> resultType);

	/**
	 * Whether a script name is registered.
	 * @param name the script name
	 * @return {@code true} when registered
	 */
	boolean isRegistered(String name);

}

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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.cluster.SlotHash;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.ArbitraryEvalDisabledException;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.retry.RetryMatrix;
import io.github.easyredis.core.script.LuaScript;
import io.github.easyredis.core.script.ScriptManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link ScriptOps}. Executes via {@code EVALSHA}; a {@code NOSCRIPT}
 * reply triggers {@code SCRIPT LOAD} plus one {@code EVALSHA} retry on the same
 * connection, which keeps script-cache warm-up node-local in cluster mode. Scripts are
 * classified {@code LUA} and are never retried by the retry matrix.
 */
final class LettuceScriptOps extends OpsSupport implements ScriptOps {

	private final ScriptManager scriptManager;

	private final boolean allowArbitraryEval;

	LettuceScriptOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor, ScriptManager scriptManager,
			boolean allowArbitraryEval) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
		this.scriptManager = scriptManager;
		this.allowArbitraryEval = allowArbitraryEval;
	}

	@Override
	public void register(LuaScript script) {
		this.scriptManager.register(script);
	}

	@Override
	public boolean isRegistered(String name) {
		return this.scriptManager.isRegistered(name);
	}

	@Override
	public <T> T execute(String name, List<String> keys, List<Object> args, Class<T> resultType) {
		byte[] raw = executeRegistered(name, keys, args, false);
		return decodeValue(raw, resultType);
	}

	@Override
	public byte[] executeRaw(String name, List<String> keys, List<Object> args) {
		return executeRegistered(name, keys, args, true);
	}

	private byte[] executeRegistered(String name, List<String> keys, List<Object> args, boolean rawArgs) {
		LuaScript script = this.scriptManager.require(name);
		byte[][] encodedKeys = encodeKeys(keys);
		byte[][] encodedArgs = rawArgs ? encodeRawScriptArgs(args) : encodeArgs(args);
		enforceScriptSameSlot(encodedKeys);
		return this.executor.execute("script:evalsha", RetryMatrix.CommandCategory.LUA, false,
				sizeOf(encodedKeys) + sizeOf(encodedArgs), scriptDetail(name), connection -> {
					RedisCommands<byte[], byte[]> commands = syncCommands(connection);
					try {
						return commands.evalsha(script.getSha1(), ScriptOutputType.VALUE, encodedKeys, encodedArgs);
					}
					catch (RedisNoScriptException ex) {
						commands.scriptLoad(script.getSource().getBytes(StandardCharsets.UTF_8));
						return commands.evalsha(script.getSha1(), ScriptOutputType.VALUE, encodedKeys, encodedArgs);
					}
				});
	}

	@Override
	public <T> T eval(String source, List<String> keys, List<Object> args, Class<T> resultType) {
		if (!this.allowArbitraryEval) {
			throw new ArbitraryEvalDisabledException(instanceName());
		}
		if (source == null || source.trim().isEmpty()) {
			throw new IllegalArgumentException("script source must not be blank");
		}
		byte[][] encodedKeys = encodeKeys(keys);
		byte[][] encodedArgs = encodeArgs(args);
		enforceScriptSameSlot(encodedKeys);
		byte[] raw = this.executor.execute("script:eval", RetryMatrix.CommandCategory.LUA, false,
				sizeOf(encodedKeys) + sizeOf(encodedArgs), scriptDetail(source),
				connection -> syncCommands(connection).eval(source, ScriptOutputType.VALUE, encodedKeys, encodedArgs));
		return decodeValue(raw, resultType);
	}

	private void enforceScriptSameSlot(byte[][] encodedKeys) {
		if (mode() != RedisMode.CLUSTER || encodedKeys.length < 2) {
			return;
		}
		Set<Integer> slots = new LinkedHashSet<>();
		for (byte[] key : encodedKeys) {
			slots.add(SlotHash.getSlot(key));
			if (slots.size() > 1) {
				throw new CrossSlotException(instanceName(), slots, encodedKeys.length);
			}
		}
	}

	private byte[][] encodeKeys(List<String> keys) {
		List<byte[]> encoded = new ArrayList<>(keys.size());
		for (String key : keys) {
			encoded.add(encodeKey(key));
		}
		return encoded.toArray(new byte[0][]);
	}

	private byte[][] encodeArgs(List<Object> args) {
		List<byte[]> encoded = new ArrayList<>(args.size());
		for (Object arg : args) {
			encoded.add(encodeValue(arg));
		}
		return encoded.toArray(new byte[0][]);
	}

	private static long sizeOf(byte[][] values) {
		long size = 0;
		for (byte[] value : values) {
			size += value.length;
		}
		return size;
	}

}

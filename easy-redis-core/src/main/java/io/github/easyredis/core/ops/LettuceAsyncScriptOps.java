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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.cluster.SlotHash;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.ArbitraryEvalDisabledException;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.script.LuaScript;
import io.github.easyredis.core.script.ScriptManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link AsyncScriptOps}. Same {@code EVALSHA} plus node-local
 * {@code NOSCRIPT} recovery semantics as the synchronous variant; asynchronous calls are
 * never retried automatically.
 */
final class LettuceAsyncScriptOps extends OpsSupport implements AsyncScriptOps {

	private final ScriptManager scriptManager;

	private final boolean allowArbitraryEval;

	LettuceAsyncScriptOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor, ScriptManager scriptManager,
			boolean allowArbitraryEval) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
		this.scriptManager = scriptManager;
		this.allowArbitraryEval = allowArbitraryEval;
	}

	@Override
	public <T> CompletableFuture<T> execute(String name, List<String> keys, List<Object> args, Class<T> resultType) {
		return executeRegistered(name, keys, args, false).thenApply(raw -> decodeValue(raw, resultType));
	}

	@Override
	public CompletableFuture<byte[]> executeRaw(String name, List<String> keys, List<Object> args) {
		return executeRegistered(name, keys, args, true);
	}

	private CompletableFuture<byte[]> executeRegistered(String name, List<String> keys, List<Object> args,
			boolean rawArgs) {
		LuaScript script = this.scriptManager.require(name);
		byte[][] encodedKeys = encodeKeys(keys);
		byte[][] encodedArgs = rawArgs ? encodeRawScriptArgs(args) : encodeArgs(args);
		enforceScriptSameSlot(encodedKeys);
		return this.executor.executeAsync("script:evalsha", false, sizeOf(encodedKeys) + sizeOf(encodedArgs),
				scriptDetail(name),
				connection -> evalshaWithRecovery(asyncCommands(connection), script, encodedKeys, encodedArgs));
	}

	@Override
	public <T> CompletableFuture<T> eval(String source, List<String> keys, List<Object> args, Class<T> resultType) {
		if (!this.allowArbitraryEval) {
			throw new ArbitraryEvalDisabledException(instanceName());
		}
		if (source == null || source.trim().isEmpty()) {
			throw new IllegalArgumentException("script source must not be blank");
		}
		byte[][] encodedKeys = encodeKeys(keys);
		byte[][] encodedArgs = encodeArgs(args);
		enforceScriptSameSlot(encodedKeys);
		return this.executor.executeAsync("script:eval", false, sizeOf(encodedKeys) + sizeOf(encodedArgs),
				scriptDetail(source),
				connection -> asyncCommands(connection)
					.<byte[]>eval(source, ScriptOutputType.VALUE, encodedKeys, encodedArgs)
					.thenApply(raw -> decodeValue(raw, resultType)));
	}

	private static CompletionStage<byte[]> evalshaWithRecovery(RedisAsyncCommands<byte[], byte[]> commands,
			LuaScript script, byte[][] keys, byte[][] args) {
		CompletableFuture<byte[]> result = new CompletableFuture<>();
		commands.<byte[]>evalsha(script.getSha1(), ScriptOutputType.VALUE, keys, args)
			.whenComplete((value, failure) -> {
				if (failure == null) {
					result.complete(value);
					return;
				}
				Throwable cause = (failure instanceof java.util.concurrent.CompletionException) ? failure.getCause()
						: failure;
				if (!(cause instanceof RedisNoScriptException)) {
					result.completeExceptionally(cause);
					return;
				}
				commands.scriptLoad(script.getSource().getBytes(StandardCharsets.UTF_8))
					.whenComplete((digest, loadFailure) -> {
						if (loadFailure != null) {
							result.completeExceptionally(loadFailure);
							return;
						}
						commands.<byte[]>evalsha(script.getSha1(), ScriptOutputType.VALUE, keys, args)
							.whenComplete((value2, second) -> {
								if (second != null) {
									result.completeExceptionally(second);
								}
								else {
									result.complete(value2);
								}
							});
					});
			});
		return result;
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

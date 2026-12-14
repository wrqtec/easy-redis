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
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous counterpart of {@link ScriptOps}. Futures complete on Lettuce's event
 * loop; offload blocking work. Script executions are never retried automatically.
 *
 * @since 1.0.0
 */
public interface AsyncScriptOps {

	/**
	 * Execute a registered script asynchronously.
	 * @param <T> the result type
	 * @param name the registered script name
	 * @param keys the {@code KEYS} arguments; same-slot in cluster mode
	 * @param args the {@code ARGV} arguments
	 * @param resultType the expected result type
	 * @return a future of the decoded result
	 */
	<T> CompletableFuture<T> execute(String name, List<String> keys, List<Object> args, Class<T> resultType);

	/**
	 * Execute a registered script asynchronously without applying the business-value
	 * serializer. Raw {@code ARGV} values must be {@code byte[]}, {@link String},
	 * {@link Number}, {@link Boolean} or {@link Character}; strings and scalars use their
	 * UTF-8 textual representation and byte arrays are copied. Other objects and null
	 * arguments fail before dispatch.
	 * @param name the registered script name
	 * @param keys the {@code KEYS} arguments
	 * @param args the raw {@code ARGV} arguments
	 * @return a future of the raw reply
	 */
	CompletableFuture<byte[]> executeRaw(String name, List<String> keys, List<Object> args);

	/**
	 * Execute inline Lua source asynchronously; gated by
	 * {@code ScriptingSettings#isAllowArbitraryEval()}.
	 * @param <T> the result type
	 * @param source the Lua source
	 * @param keys the {@code KEYS} arguments
	 * @param args the {@code ARGV} arguments
	 * @param resultType the expected result type
	 * @return a future of the decoded result
	 */
	<T> CompletableFuture<T> eval(String source, List<String> keys, List<Object> args, Class<T> resultType);

}

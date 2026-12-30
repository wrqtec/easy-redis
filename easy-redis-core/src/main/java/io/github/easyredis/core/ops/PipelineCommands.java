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

import java.time.Duration;

import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.exception.BigKeyRejectedException;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.exception.QueueFullException;
import io.github.easyredis.core.exception.TtlRequiredException;
import io.github.easyredis.core.serializer.TypeRef;

/**
 * Constrained command view handed to a {@link PipelineCallback}. Commands take logical
 * keys ({@code String}) — the single {@code KeyCodec} encodes every key, values are
 * serialized with the instance serializer, and writes run the same policy hooks as the
 * single-command API (require-ttl, big-key). There is deliberately no access to raw
 * connections or {@code byte[]} APIs, so a pipeline can never bypass key encoding,
 * serialization or policy enforcement.
 *
 * <p>
 * The view is valid only inside the callback. Each method buffers one command on the
 * exclusively borrowed connection (auto-flush disabled); nothing is sent until the
 * callback returns and the batch is flushed with one deadline. The batch is bounded
 * ({@link CapacitySettings#getMaxPipelineCommands() getMaxPipelineCommands} commands,
 * {@link CapacitySettings#getMaxPipelineBytes() getMaxPipelineBytes} estimated payload
 * bytes) and overflow fails fast with {@link QueueFullException}.
 *
 * @author Easy Redis contributors
 */
public interface PipelineCommands {

	/**
	 * Buffer a {@code GET}. The stored bytes are deserialized with the instance
	 * serializer.
	 * @param key the logical key
	 * @param type the expected value type
	 * @param <T> value type
	 * @return the handle identifying this command in the {@link PipelineResult}
	 * @throws QueueFullException when the batch budget is exhausted
	 */
	<T> PipelineHandle get(String key, Class<T> type);

	/**
	 * Buffer a {@code GET} with a generic value type.
	 * @param key the logical key
	 * @param type the expected value type
	 * @param <T> value type
	 * @return the handle identifying this command in the {@link PipelineResult}
	 * @throws QueueFullException when the batch budget is exhausted
	 */
	<T> PipelineHandle get(String key, TypeRef<T> type);

	/**
	 * Buffer a {@code SET} without an explicit TTL. Runs the require-ttl and big-key
	 * policy hooks like {@code StringOps#set}.
	 * @param key the logical key
	 * @param value the value, serialized with the instance serializer
	 * @return the handle identifying this command in the {@link PipelineResult}
	 * @throws TtlRequiredException when the require-ttl policy rejects a TTL-less write
	 * @throws BigKeyRejectedException when the big-key policy rejects the value
	 * @throws QueueFullException when the batch budget is exhausted
	 */
	PipelineHandle set(String key, Object value);

	/**
	 * Buffer a {@code SET} with an explicit TTL.
	 * @param key the logical key
	 * @param value the value, serialized with the instance serializer
	 * @param ttl the time-to-live, must be positive
	 * @return the handle identifying this command in the {@link PipelineResult}
	 * @throws BigKeyRejectedException when the big-key policy rejects the value
	 * @throws QueueFullException when the batch budget is exhausted
	 */
	PipelineHandle set(String key, Object value, Duration ttl);

	/**
	 * Buffer a {@code DEL} over one or more keys. In cluster mode with the strict
	 * cross-slot policy all keys must hash to the same slot.
	 * @param keys the logical keys, at least one
	 * @return the handle identifying this command in the {@link PipelineResult}; the
	 * value is the number of removed keys
	 * @throws CrossSlotException when the strict policy rejects the key set
	 * @throws QueueFullException when the batch budget is exhausted
	 */
	PipelineHandle delete(String... keys);

	/**
	 * Buffer a {@code PEXPIRE}.
	 * @param key the logical key
	 * @param ttl the time-to-live, must be positive
	 * @return the handle identifying this command in the {@link PipelineResult}; the
	 * value is {@code true} when the timeout was set
	 * @throws QueueFullException when the batch budget is exhausted
	 */
	PipelineHandle expire(String key, Duration ttl);

	/**
	 * Buffer an {@code INCR}.
	 * @param key the logical key
	 * @return the handle identifying this command in the {@link PipelineResult}; the
	 * value is the post-increment number
	 * @throws QueueFullException when the batch budget is exhausted
	 */
	PipelineHandle increment(String key);

	/**
	 * Buffer an {@code HGETALL}. Hash fields are decoded as UTF-8, hash values are
	 * deserialized with the instance serializer.
	 * @param key the logical key
	 * @param valueType the expected hash value type
	 * @param <T> hash value type
	 * @return the handle identifying this command in the {@link PipelineResult}; the
	 * value is the field-to-value map
	 * @throws QueueFullException when the batch budget is exhausted
	 */
	<T> PipelineHandle getAll(String key, Class<T> valueType);

	/**
	 * Buffer a {@code PING}.
	 * @return the handle identifying this command in the {@link PipelineResult}; the
	 * value is the server reply
	 */
	PipelineHandle ping();

}

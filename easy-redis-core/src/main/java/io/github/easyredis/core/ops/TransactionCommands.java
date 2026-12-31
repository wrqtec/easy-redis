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
 * Constrained command view handed to a {@link TransactionCallback}. Like
 * {@link PipelineCommands}, every key goes through the single {@code KeyCodec}, values
 * are serialized with the instance serializer, and writes run the same policy hooks as
 * the single-command API; there is deliberately no access to raw connections or
 * {@code byte[]} APIs.
 *
 * <p>
 * The view is valid only inside the callback. Commands are buffered locally, then queued
 * between {@code MULTI} and {@code EXEC} on one dedicated master connection after the
 * callback returns; a failed callback sends no Redis command. Their futures complete when
 * {@code EXEC} runs. In cluster mode every key of one transaction must hash to the same
 * slot — a mismatch fails fast with {@link CrossSlotException} at enqueue time, before
 * any Redis command is sent. The queue is bounded
 * ({@link CapacitySettings#getMaxPipelineCommands() getMaxPipelineCommands} commands,
 * {@link CapacitySettings#getMaxPipelineBytes() getMaxPipelineBytes} estimated payload
 * bytes).
 *
 * @since 1.0.0
 */
public interface TransactionCommands {

	/**
	 * Queue a {@code GET}. The stored bytes are deserialized with the instance
	 * serializer.
	 * @param key the logical key
	 * @param type the expected value type
	 * @param <T> value type
	 * @return the handle identifying this command in the {@link MultiResult}
	 * @throws CrossSlotException when the key hashes to a different slot than earlier
	 * commands of this transaction
	 * @throws QueueFullException when the queue budget is exhausted
	 */
	<T> MultiHandle get(String key, Class<T> type);

	/**
	 * Queue a {@code GET} with a generic value type.
	 * @param key the logical key
	 * @param type the expected value type
	 * @param <T> value type
	 * @return the handle identifying this command in the {@link MultiResult}
	 * @throws CrossSlotException when the key hashes to a different slot than earlier
	 * commands of this transaction
	 * @throws QueueFullException when the queue budget is exhausted
	 */
	<T> MultiHandle get(String key, TypeRef<T> type);

	/**
	 * Queue a {@code SET} without an explicit TTL. Runs the require-ttl and big-key
	 * policy hooks like {@code StringOps#set}.
	 * @param key the logical key
	 * @param value the value, serialized with the instance serializer
	 * @return the handle identifying this command in the {@link MultiResult}
	 * @throws TtlRequiredException when the require-ttl policy rejects a TTL-less write
	 * @throws BigKeyRejectedException when the big-key policy rejects the value
	 * @throws CrossSlotException when the key hashes to a different slot than earlier
	 * commands of this transaction
	 * @throws QueueFullException when the queue budget is exhausted
	 */
	MultiHandle set(String key, Object value);

	/**
	 * Queue a {@code SET} with an explicit TTL.
	 * @param key the logical key
	 * @param value the value, serialized with the instance serializer
	 * @param ttl the time-to-live, must be positive
	 * @return the handle identifying this command in the {@link MultiResult}
	 * @throws BigKeyRejectedException when the big-key policy rejects the value
	 * @throws CrossSlotException when the key hashes to a different slot than earlier
	 * commands of this transaction
	 * @throws QueueFullException when the queue budget is exhausted
	 */
	MultiHandle set(String key, Object value, Duration ttl);

	/**
	 * Queue a {@code DEL} over one or more keys.
	 * @param keys the logical keys, at least one
	 * @return the handle identifying this command in the {@link MultiResult}; the value
	 * is the number of removed keys
	 * @throws CrossSlotException when the keys do not share one hash slot, or when they
	 * hash to a different slot than earlier commands of this transaction
	 * @throws QueueFullException when the queue budget is exhausted
	 */
	MultiHandle delete(String... keys);

	/**
	 * Queue a {@code PEXPIRE}.
	 * @param key the logical key
	 * @param ttl the time-to-live, must be positive
	 * @return the handle identifying this command in the {@link MultiResult}; the value
	 * is {@code true} when the timeout was set
	 * @throws CrossSlotException when the key hashes to a different slot than earlier
	 * commands of this transaction
	 * @throws QueueFullException when the queue budget is exhausted
	 */
	MultiHandle expire(String key, Duration ttl);

	/**
	 * Queue an {@code INCR}.
	 * @param key the logical key
	 * @return the handle identifying this command in the {@link MultiResult}; the value
	 * is the post-increment number
	 * @throws CrossSlotException when the key hashes to a different slot than earlier
	 * commands of this transaction
	 * @throws QueueFullException when the queue budget is exhausted
	 */
	MultiHandle increment(String key);

	/**
	 * Queue an {@code HGETALL}. Hash fields are decoded as UTF-8, hash values are
	 * deserialized with the instance serializer.
	 * @param key the logical key
	 * @param valueType the expected hash value type
	 * @param <T> hash value type
	 * @return the handle identifying this command in the {@link MultiResult}; the value
	 * is the field-to-value map
	 * @throws CrossSlotException when the key hashes to a different slot than earlier
	 * commands of this transaction
	 * @throws QueueFullException when the queue budget is exhausted
	 */
	<T> MultiHandle getAll(String key, Class<T> valueType);

	/**
	 * Queue a {@code PING}.
	 * @return the handle identifying this command in the {@link MultiResult}; the value
	 * is the server reply
	 */
	MultiHandle ping();

}

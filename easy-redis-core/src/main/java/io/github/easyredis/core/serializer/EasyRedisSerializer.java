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
package io.github.easyredis.core.serializer;

import java.lang.reflect.Type;

/**
 * Pluggable value serializer. Keys are always encoded by the {@code KeyCodec} (UTF-8
 * strings); only values flow through this SPI. Implementations live in separate modules
 * (Jackson, Fastjson2, Kryo) so optional dependencies never enter the core class-loading
 * path.
 *
 * <p>
 * Fixed null contract:
 * <ul>
 * <li>{@code serialize(null)} is rejected with {@link IllegalArgumentException} — core
 * refuses null value parameters before they reach Redis.</li>
 * <li>{@code deserialize(null, ...)} is rejected with {@link IllegalArgumentException} —
 * a missing Redis value is handled by the Ops signatures (null/{@code Optional}), never
 * passed here.</li>
 * <li>An empty {@code byte[]} is a distinct input, not {@code null}: it signals corrupt
 * or truncated data and must raise
 * {@link io.github.easyredis.core.exception.RedisSerializationException}, never a silent
 * {@code null}.</li>
 * <li>The cache-penetration NULL is a versioned, dedicated envelope written by the cache
 * component; it is unambiguous from both a missing value and a business empty
 * object.</li>
 * </ul>
 *
 * <p>
 * Implementations must be immutable and thread-safe; non-thread-safe libraries (Kryo) use
 * a {@link ThreadLocal} or a bounded pool internally.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisSerializer {

	/**
	 * The stable identifier embedded in written envelopes, e.g. {@code "jackson"}. Used
	 * to detect serializer hot-swapping and to route format migrations.
	 * @return the serializer id, never {@code null} or empty
	 */
	String serializerId();

	/**
	 * Serialize a value.
	 * @param obj the value, never {@code null}
	 * @return the bytes, never {@code null} or empty
	 */
	byte[] serialize(Object obj);

	/**
	 * Deserialize bytes into the explicitly requested target type. Every implementation
	 * must support explicit target types.
	 * @param bytes the stored bytes, never {@code null}
	 * @param type the target type (a {@link Class} or a {@code ParameterizedType}, see
	 * {@link TypeRef})
	 * @param <T> the target type
	 * @return the value, never {@code null} for valid input
	 */
	<T> T deserialize(byte[] bytes, Type type);

}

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

import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.exception.SerializerCapabilityException;

/**
 * Support methods enforcing the shared serializer contract for all implementations.
 *
 * @author Easy Redis contributors
 */
public final class Serializers {

	/**
	 * The canonical envelope field carrying the format version.
	 */
	public static final String FIELD_VERSION = "v";

	/**
	 * The canonical envelope field pinning the serializer id.
	 */
	public static final String FIELD_SERIALIZER = "s";

	/**
	 * The canonical envelope field carrying the controlled type metadata.
	 */
	public static final String FIELD_TYPE = "t";

	/**
	 * The canonical envelope field carrying the payload.
	 */
	public static final String FIELD_PAYLOAD = "p";

	private Serializers() {
	}

	/**
	 * Return the serializer narrowed to {@link SelfDescribingRedisSerializer}, or throw
	 * the capability exception the untyped read API is specified to raise.
	 * @param serializer the active serializer, never {@code null}
	 * @return the serializer as self-describing
	 */
	public static SelfDescribingRedisSerializer requireSelfDescribing(EasyRedisSerializer serializer) {
		if (serializer instanceof SelfDescribingRedisSerializer) {
			return (SelfDescribingRedisSerializer) serializer;
		}
		throw new SerializerCapabilityException(serializer.serializerId(), "type-less (self-describing) reads");
	}

	/**
	 * Validate input bytes against the fixed null contract: {@code null} is rejected, an
	 * empty array is corrupt data, never a silent {@code null}.
	 * @param bytes the stored bytes
	 * @return the validated bytes
	 */
	public static byte[] requireNonEmpty(byte[] bytes) {
		if (bytes == null) {
			throw new IllegalArgumentException("bytes must not be null; a missing Redis value is handled by the Ops");
		}
		if (bytes.length == 0) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"empty byte[] is corrupt data, not a null value", null);
		}
		return bytes;
	}

	/**
	 * Validate a value to serialize against the fixed null contract.
	 * @param value the value
	 * @return the validated value
	 */
	public static Object requireValue(Object value) {
		if (value == null) {
			throw new IllegalArgumentException("value must not be null; core rejects null value parameters");
		}
		return value;
	}

}

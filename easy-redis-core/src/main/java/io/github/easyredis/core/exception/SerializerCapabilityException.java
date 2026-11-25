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
package io.github.easyredis.core.exception;

/**
 * Raised when an operation requires a serializer capability the active serializer does
 * not provide — e.g. a type-less {@code get(key)} against a serializer without
 * self-describing format support. This is a configuration/capability error, not a data
 * corruption; it must fail fast and never silently fall back.
 *
 * @author Easy Redis contributors
 */
public final class SerializerCapabilityException extends RedisSerializationException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param serializerId the active serializer id
	 * @param capability the missing capability description
	 */
	public SerializerCapabilityException(String serializerId, String capability) {
		super(EasyRedisErrorCode.SERIALIZATION_UNSUPPORTED, "serializer '" + serializerId + "' does not support "
				+ capability + "; use the typed API or configure a self-describing serializer", null);
	}

}

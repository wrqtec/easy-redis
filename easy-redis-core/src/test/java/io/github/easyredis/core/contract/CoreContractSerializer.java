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

package io.github.easyredis.core.contract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Type;

import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * JDK-serialization based serializer for the core client TCK. It exercises the real
 * serializer wiring (POJO round-trip through {@code String}/{@code Hash} ops, pub/sub
 * payloads, script arguments and results) without pulling a serializer module into core
 * tests, which would create a module dependency cycle.
 *
 * @author Easy Redis contributors
 */
final class CoreContractSerializer implements EasyRedisSerializer {

	static final CoreContractSerializer INSTANCE = new CoreContractSerializer();

	private CoreContractSerializer() {
	}

	@Override
	public String serializerId() {
		return "core-contract-jdk";
	}

	@Override
	public byte[] serialize(Object obj) {
		if (obj == null) {
			throw new IllegalArgumentException("obj must not be null");
		}
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			try (ObjectOutputStream objects = new ObjectOutputStream(out)) {
				objects.writeObject(obj);
			}
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"Failed to serialize " + obj.getClass().getName(), ex);
		}
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T deserialize(byte[] bytes, Type type) {
		if (bytes == null) {
			throw new IllegalArgumentException("bytes must not be null");
		}
		if (bytes.length == 0) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"Cannot deserialize an empty payload", null);
		}
		try {
			try (ObjectInputStream objects = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
				return (T) objects.readObject();
			}
		}
		catch (IOException | ClassNotFoundException ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"Failed to deserialize payload as " + type.getTypeName(), ex);
		}
	}

}

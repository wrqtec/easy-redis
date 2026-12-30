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
package io.github.easyredis.serializer.fastjson2;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.SelfDescribingRedisSerializer;
import io.github.easyredis.core.serializer.SerializerMigrationPolicy;
import io.github.easyredis.core.serializer.Serializers;

/**
 * Fastjson2-based {@link SelfDescribingRedisSerializer}: values are written as a
 * versioned envelope {@code {"v":1,"s":"fastjson2","t":"<runtime class>","p":<payload>}}
 * carrying controlled type metadata, enabling type-less reads. Uncontrolled Fastjson2
 * AutoType is never enabled; type metadata is only resolved through the configured
 * package-prefix whitelist.
 *
 * <p>
 * Instances are immutable and thread-safe. Configure via {@link #builder() builder}.
 *
 * @author Easy Redis contributors
 */
public final class Fastjson2EasyRedisSerializer implements SelfDescribingRedisSerializer {

	/**
	 * Stable serializer id embedded in written envelopes.
	 */
	public static final String SERIALIZER_ID = "fastjson2";

	/**
	 * Envelope format version written and read by this implementation.
	 */
	public static final int FORMAT_VERSION = 1;

	private static final String FIELD_VERSION = "v";

	private static final String FIELD_SERIALIZER = "s";

	private static final String FIELD_TYPE = "t";

	private static final String FIELD_PAYLOAD = "p";

	private final List<String> allowedTypePackages;

	private final SerializerMigrationPolicy migrationPolicy;

	private Fastjson2EasyRedisSerializer(List<String> allowedTypePackages, SerializerMigrationPolicy migrationPolicy) {
		this.allowedTypePackages = allowedTypePackages;
		this.migrationPolicy = migrationPolicy;
	}

	/**
	 * Create a builder for {@link Fastjson2EasyRedisSerializer}.
	 * @return a new builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	@Override
	public String serializerId() {
		return SERIALIZER_ID;
	}

	@Override
	public byte[] serialize(Object obj) {
		Serializers.requireValue(obj);
		try {
			JSONObject envelope = new JSONObject();
			envelope.put(FIELD_VERSION, FORMAT_VERSION);
			envelope.put(FIELD_SERIALIZER, SERIALIZER_ID);
			envelope.put(FIELD_TYPE, obj.getClass().getName());
			envelope.put(FIELD_PAYLOAD, obj);
			return JSON.toJSONBytes(envelope);
		}
		catch (Exception ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"failed to serialize " + obj.getClass().getName(), ex);
		}
	}

	@Override
	public <T> T deserialize(byte[] bytes, Type type) {
		if (type == null) {
			throw new IllegalArgumentException("type must not be null");
		}
		JSONObject envelope = readEnvelope(bytes);
		try {
			return envelope.getObject(FIELD_PAYLOAD, type);
		}
		catch (Exception ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"failed to deserialize payload as " + type.getTypeName(), ex);
		}
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T deserializeSelfDescribing(byte[] bytes) {
		JSONObject envelope = readEnvelope(bytes);
		Object typeNode = envelope.get(FIELD_TYPE);
		if (!(typeNode instanceof String)) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"self-describing envelope is missing controlled type metadata", null);
		}
		Class<?> type = resolveWhitelistedType((String) typeNode);
		try {
			return (T) envelope.getObject(FIELD_PAYLOAD, type);
		}
		catch (Exception ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"failed to deserialize payload as " + typeNode, ex);
		}
	}

	private JSONObject readEnvelope(byte[] bytes) {
		Serializers.requireNonEmpty(bytes);
		final JSONObject envelope;
		try {
			envelope = JSON.parseObject(bytes);
		}
		catch (Exception ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"stored bytes are not a valid JSON envelope", ex);
		}
		if (envelope == null) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"stored bytes are not a JSON envelope object", null);
		}
		Object version = envelope.get(FIELD_VERSION);
		if (!(version instanceof Number)) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"envelope is missing its format version", null);
		}
		if (((Number) version).intValue() != FORMAT_VERSION) {
			this.migrationPolicy.checkReadable(SERIALIZER_ID, ((Number) version).intValue());
		}
		Object serializer = envelope.get(FIELD_SERIALIZER);
		if (!(serializer instanceof String) || !SERIALIZER_ID.equals(serializer)) {
			throw new RedisSerializationException(
					EasyRedisErrorCode.SERIALIZATION_UNSUPPORTED, "envelope was written by serializer '" + serializer
							+ "' but '" + SERIALIZER_ID + "' is configured; serializer hot-swapping is forbidden",
					null);
		}
		if (!envelope.containsKey(FIELD_PAYLOAD)) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"envelope is missing its payload", null);
		}
		return envelope;
	}

	private Class<?> resolveWhitelistedType(String typeName) {
		for (String prefix : this.allowedTypePackages) {
			if (typeName.equals(prefix) || typeName.startsWith(prefix + ".")) {
				try {
					return Class.forName(typeName, false, Thread.currentThread().getContextClassLoader());
				}
				catch (ClassNotFoundException ex) {
					throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
							"type '" + typeName + "' from the envelope is not on the classpath", ex);
				}
			}
		}
		throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_UNSUPPORTED,
				"type '" + typeName
						+ "' is not in the allowed type packages; untrusted input must never bypass the whitelist",
				null);
	}

	/**
	 * Builder for {@link Fastjson2EasyRedisSerializer}.
	 */
	public static final class Builder {

		private final List<String> allowedTypePackages = new ArrayList<>();

		private SerializerMigrationPolicy migrationPolicy = SerializerMigrationPolicy.strict(FORMAT_VERSION);

		private Builder() {
		}

		/**
		 * Allow self-describing reads to resolve classes under the given package prefixes
		 * (e.g. {@code "java.util"}, {@code "com.example.domain"}). Without any allowed
		 * package, self-describing reads are disabled and only typed reads work.
		 * @param packagePrefixes the package prefixes to whitelist
		 * @return this builder
		 */
		public Builder allowedTypePackages(String... packagePrefixes) {
			for (String prefix : packagePrefixes) {
				if (prefix == null || prefix.isEmpty()) {
					throw new IllegalArgumentException("package prefixes must not be null or empty");
				}
				this.allowedTypePackages.add(prefix);
			}
			return this;
		}

		/**
		 * Set the format-migration policy for a migration window: the read whitelist may
		 * accept legacy versions while writes keep using {@link #FORMAT_VERSION
		 * FORMAT_VERSION}. The policy's write version must equal {@link #FORMAT_VERSION
		 * FORMAT_VERSION} — this implementation never writes a different format.
		 * @param migrationPolicy the policy, must not be null
		 * @return this builder
		 */
		public Builder migrationPolicy(SerializerMigrationPolicy migrationPolicy) {
			if (migrationPolicy == null) {
				throw new IllegalArgumentException("migrationPolicy must not be null");
			}
			if (migrationPolicy.getWriteVersion() != FORMAT_VERSION) {
				throw new IllegalArgumentException("migration policy write version " + migrationPolicy.getWriteVersion()
						+ " does not match the format version " + FORMAT_VERSION + " written by this serializer");
			}
			this.migrationPolicy = migrationPolicy;
			return this;
		}

		/**
		 * Build the immutable, thread-safe serializer.
		 * @return the serializer
		 */
		public Fastjson2EasyRedisSerializer build() {
			return new Fastjson2EasyRedisSerializer(
					Collections.unmodifiableList(new ArrayList<>(this.allowedTypePackages)), this.migrationPolicy);
		}

	}

}

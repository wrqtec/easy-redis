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
package io.github.easyredis.serializer.kryo;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;

import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.Envelopes;
import io.github.easyredis.core.serializer.SelfDescribingRedisSerializer;
import io.github.easyredis.core.serializer.SerializerMigrationPolicy;
import io.github.easyredis.core.serializer.Serializers;

/**
 * Kryo-based {@link SelfDescribingRedisSerializer}: values are written inside the same
 * versioned envelope used by every implementation, {@code {"v":1,"s":"kryo","t":"<runtime
 * class>","p":"<Base64 Kryo bytes>"}}, so format version, serializer identity and
 * controlled type metadata stay recognizable across serializers. Kryo runs with
 * {@code registrationRequired(true)}: every serialized or resolved class must be
 * explicitly registered via the builder, keeping untrusted input from instantiating
 * arbitrary classes.
 *
 * <p>
 * Kryo is not thread-safe; instances guard it behind a {@link ThreadLocal}, so the
 * serializer itself is immutable and thread-safe. Configure via {@link #builder()
 * builder}.
 *
 * @author Easy Redis contributors
 */
public final class KryoEasyRedisSerializer implements SelfDescribingRedisSerializer {

	/**
	 * Stable serializer id embedded in written envelopes.
	 */
	public static final String SERIALIZER_ID = "kryo";

	/**
	 * Envelope format version written and read by this implementation.
	 */
	public static final int FORMAT_VERSION = 1;

	private static final String FIELD_VERSION = "v";

	private static final String FIELD_SERIALIZER = "s";

	private static final String FIELD_TYPE = "t";

	private static final String FIELD_PAYLOAD = "p";

	private final ThreadLocal<Kryo> kryoHolder;

	private final List<String> allowedTypePackages;

	private final SerializerMigrationPolicy migrationPolicy;

	private KryoEasyRedisSerializer(List<Class<?>> registeredClasses, List<String> allowedTypePackages,
			SerializerMigrationPolicy migrationPolicy) {
		this.allowedTypePackages = allowedTypePackages;
		this.migrationPolicy = migrationPolicy;
		List<Class<?>> registrations = new ArrayList<>(registeredClasses);
		this.kryoHolder = ThreadLocal.withInitial(() -> {
			Kryo kryo = new Kryo();
			kryo.setRegistrationRequired(true);
			for (Class<?> type : registrations) {
				kryo.register(type);
			}
			return kryo;
		});
	}

	/**
	 * Create a builder for {@link KryoEasyRedisSerializer}.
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
		final byte[] payload;
		try {
			Output output = new Output(256, -1);
			this.kryoHolder.get().writeClassAndObject(output, obj);
			payload = output.toBytes();
		}
		catch (RuntimeException ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"failed to serialize " + obj.getClass().getName(), ex);
		}
		String envelope = "{\"v\":" + FORMAT_VERSION + ",\"s\":\"" + SERIALIZER_ID + "\",\"t\":\""
				+ obj.getClass().getName() + "\",\"p\":\"" + Base64.getEncoder().encodeToString(payload) + "\"}";
		return envelope.getBytes(StandardCharsets.UTF_8);
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T deserialize(byte[] bytes, Type type) {
		if (type == null) {
			throw new IllegalArgumentException("type must not be null");
		}
		LinkedHashMap<String, String> envelope = readEnvelope(bytes);
		byte[] payload = decodePayload(envelope.get(FIELD_PAYLOAD));
		return (T) readPayload(payload, rawClass(type), type.getTypeName());
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T deserializeSelfDescribing(byte[] bytes) {
		LinkedHashMap<String, String> envelope = readEnvelope(bytes);
		String typeName = envelope.get(FIELD_TYPE);
		if (typeName == null) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"self-describing envelope is missing controlled type metadata", null);
		}
		Class<?> type = resolveWhitelistedType(typeName);
		try {
			this.kryoHolder.get().getRegistration(type);
		}
		catch (IllegalArgumentException ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED, "type '" + typeName
					+ "' is whitelisted but not registered with Kryo; " + "register it via builder.register(...)", ex);
		}
		byte[] payload = decodePayload(envelope.get(FIELD_PAYLOAD));
		return (T) readPayload(payload, type, typeName);
	}

	private Object readPayload(byte[] payload, Class<?> expectedType, String expectedDescription) {
		final Object value;
		try {
			value = this.kryoHolder.get().readClassAndObject(new Input(payload));
		}
		catch (RuntimeException ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"failed to deserialize payload as " + expectedDescription, ex);
		}
		if (value == null || !expectedType.isInstance(value)) {
			String actual = (value != null) ? value.getClass().getName() : "null";
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"payload holds " + actual + " which is not assignable to " + expectedDescription, null);
		}
		return value;
	}

	private LinkedHashMap<String, String> readEnvelope(byte[] bytes) {
		Serializers.requireNonEmpty(bytes);
		LinkedHashMap<String, String> envelope = Envelopes.topLevelFields(bytes);
		Integer version = Envelopes.asInt(envelope.get(FIELD_VERSION));
		if (version == null) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"envelope is missing its format version", null);
		}
		if (version != FORMAT_VERSION) {
			this.migrationPolicy.checkReadable(SERIALIZER_ID, version);
		}
		String serializer = envelope.get(FIELD_SERIALIZER);
		if (!SERIALIZER_ID.equals(serializer)) {
			throw new RedisSerializationException(
					EasyRedisErrorCode.SERIALIZATION_UNSUPPORTED, "envelope was written by serializer '" + serializer
							+ "' but '" + SERIALIZER_ID + "' is configured; serializer hot-swapping is forbidden",
					null);
		}
		if (!envelope.containsKey(FIELD_PAYLOAD) || envelope.get(FIELD_PAYLOAD) == null) {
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

	private static byte[] decodePayload(String base64) {
		if (base64 == null) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"envelope is missing its payload", null);
		}
		try {
			return Base64.getDecoder().decode(base64);
		}
		catch (IllegalArgumentException ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"envelope payload is not valid Base64; corrupt or truncated data", ex);
		}
	}

	private static Class<?> rawClass(Type type) {
		if (type instanceof Class) {
			return (Class<?>) type;
		}
		if (type instanceof ParameterizedType) {
			Type raw = ((ParameterizedType) type).getRawType();
			if (raw instanceof Class) {
				return (Class<?>) raw;
			}
		}
		throw new IllegalArgumentException("unsupported target type: " + type.getTypeName());
	}

	/**
	 * Builder for {@link KryoEasyRedisSerializer}.
	 */
	public static final class Builder {

		private final List<Class<?>> registeredClasses = new ArrayList<>();

		private final List<String> allowedTypePackages = new ArrayList<>();

		private SerializerMigrationPolicy migrationPolicy = SerializerMigrationPolicy.strict(FORMAT_VERSION);

		private Builder() {
		}

		/**
		 * Explicitly register the classes Kryo may serialize and deserialize.
		 * Registration order fixes the class ids written into payloads; keep it stable
		 * across deployments.
		 * @param classes the classes to register
		 * @return this builder
		 */
		public Builder register(Class<?>... classes) {
			for (Class<?> type : classes) {
				if (type == null) {
					throw new IllegalArgumentException("classes to register must not contain null");
				}
				this.registeredClasses.add(type);
			}
			return this;
		}

		/**
		 * Allow self-describing reads to resolve classes under the given package prefixes
		 * (e.g. {@code "java.util"}, {@code "com.example.domain"}). Without any allowed
		 * package, self-describing reads are disabled and only typed reads work. A
		 * whitelisted class must additionally be registered.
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
		public KryoEasyRedisSerializer build() {
			return new KryoEasyRedisSerializer(new ArrayList<>(this.registeredClasses),
					Collections.unmodifiableList(new ArrayList<>(this.allowedTypePackages)), this.migrationPolicy);
		}

	}

}

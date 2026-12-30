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
package io.github.easyredis.serializer.jackson;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.SelfDescribingRedisSerializer;
import io.github.easyredis.core.serializer.SerializerMigrationPolicy;
import io.github.easyredis.core.serializer.Serializers;

/**
 * Default {@code EasyRedisSerializer} backed by Jackson. Values are stored as a JSON
 * envelope:
 *
 * <pre>
 * { "v": 1, "s": "jackson", "t": "com.example.Foo", "p": &lt;payload&gt; }
 * </pre>
 *
 * {@code v} is the format version (readers reject newer versions — never guess),
 * {@code s} pins the serializer id so hot-swapped serializers are detected instead of
 * silently mis-read, {@code t} carries the controlled type metadata enabling
 * self-describing reads and {@code p} is the payload.
 *
 * <p>
 * The type metadata is only trusted after a strict package-prefix whitelist check —
 * untrusted input can never smuggle an arbitrary class into {@code Class.forName}. Typed
 * reads ({@code get(key, Class/TypeRef)}) do not consult {@code t} at all, so they need
 * no whitelist entry.
 *
 * <p>
 * The instance is immutable and thread-safe.
 *
 * @author Easy Redis contributors
 */
public final class JacksonEasyRedisSerializer implements SelfDescribingRedisSerializer {

	/**
	 * The serializer id embedded in every written envelope.
	 */
	public static final String SERIALIZER_ID = "jackson";

	/**
	 * The envelope format version written by this implementation.
	 */
	public static final int FORMAT_VERSION = 1;

	private static final String FIELD_VERSION = "v";

	private static final String FIELD_SERIALIZER = "s";

	private static final String FIELD_TYPE = "t";

	private static final String FIELD_PAYLOAD = "p";

	private final ObjectMapper objectMapper;

	private final List<String> allowedTypePackages;

	private final SerializerMigrationPolicy migrationPolicy;

	private JacksonEasyRedisSerializer(ObjectMapper objectMapper, List<String> allowedTypePackages,
			SerializerMigrationPolicy migrationPolicy) {
		this.objectMapper = objectMapper;
		this.allowedTypePackages = allowedTypePackages;
		this.migrationPolicy = migrationPolicy;
	}

	/**
	 * Start a builder. Without any allowed type package, self-describing reads are
	 * disabled (typed reads keep working) — the whitelist is mandatory, never defaulted
	 * open.
	 * @return a builder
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
			ObjectNode envelope = this.objectMapper.createObjectNode();
			envelope.put(FIELD_VERSION, FORMAT_VERSION);
			envelope.put(FIELD_SERIALIZER, SERIALIZER_ID);
			envelope.put(FIELD_TYPE, obj.getClass().getName());
			envelope.set(FIELD_PAYLOAD, this.objectMapper.valueToTree(obj));
			return this.objectMapper.writeValueAsBytes(envelope);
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
		JsonNode payload = readEnvelope(bytes).get(FIELD_PAYLOAD);
		try {
			JavaType javaType = this.objectMapper.constructType(type);
			return this.objectMapper.convertValue(payload, javaType);
		}
		catch (Exception ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"failed to deserialize payload as " + type.getTypeName(), ex);
		}
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T deserializeSelfDescribing(byte[] bytes) {
		JsonNode envelope = readEnvelope(bytes);
		JsonNode typeNode = envelope.get(FIELD_TYPE);
		if (typeNode == null || !typeNode.isTextual()) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"self-describing envelope is missing controlled type metadata", null);
		}
		String typeName = typeNode.asText();
		Class<?> type = resolveWhitelistedType(typeName);
		try {
			return (T) this.objectMapper.convertValue(envelope.get(FIELD_PAYLOAD), type);
		}
		catch (Exception ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"failed to deserialize payload as " + typeName, ex);
		}
	}

	private JsonNode readEnvelope(byte[] bytes) {
		Serializers.requireNonEmpty(bytes);
		final JsonNode envelope;
		try {
			envelope = this.objectMapper.readTree(bytes);
		}
		catch (Exception ex) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"stored bytes are not a valid JSON envelope", ex);
		}
		if (envelope == null || !envelope.isObject()) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"stored bytes are not a JSON envelope object", null);
		}
		JsonNode version = envelope.get(FIELD_VERSION);
		if (version == null || !version.canConvertToInt()) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"envelope is missing its format version", null);
		}
		if (version.asInt() != FORMAT_VERSION) {
			this.migrationPolicy.checkReadable(SERIALIZER_ID, version.asInt());
		}
		JsonNode serializer = envelope.get(FIELD_SERIALIZER);
		if (serializer == null || !SERIALIZER_ID.equals(serializer.asText())) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_UNSUPPORTED,
					"envelope was written by serializer '" + ((serializer != null) ? serializer.asText() : "<missing>")
							+ "' but '" + SERIALIZER_ID + "' is configured; serializer hot-swapping is forbidden",
					null);
		}
		if (!envelope.has(FIELD_PAYLOAD)) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"envelope is missing its payload", null);
		}
		return envelope;
	}

	private Class<?> resolveWhitelistedType(String typeName) {
		for (String allowedPackage : this.allowedTypePackages) {
			if (typeName.equals(allowedPackage) || typeName.startsWith(allowedPackage + ".")) {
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
	 * Builder for {@link JacksonEasyRedisSerializer}.
	 */
	public static final class Builder {

		private final List<String> allowedTypePackages = new ArrayList<>();

		private Consumer<ObjectMapper> objectMapperCustomizer = (mapper) -> {
		};

		private SerializerMigrationPolicy migrationPolicy = SerializerMigrationPolicy.strict(FORMAT_VERSION);

		private Builder() {
		}

		/**
		 * Allow self-describing reads for classes under the given package prefixes (e.g.
		 * {@code "com.example.domain"}). JDK container/primitive payloads requiring
		 * self-describing reads need explicit prefixes too, e.g. {@code "java.util"}.
		 * @param packagePrefixes allowed package prefixes
		 * @return this builder
		 */
		public Builder allowedTypePackages(String... packagePrefixes) {
			if (packagePrefixes != null) {
				for (String packagePrefix : packagePrefixes) {
					if (packagePrefix == null || packagePrefix.isEmpty()) {
						throw new IllegalArgumentException("allowed package prefixes must not be null or empty");
					}
					this.allowedTypePackages.add(packagePrefix);
				}
			}
			return this;
		}

		/**
		 * Customize the underlying {@link ObjectMapper} before it is frozen. Jackson
		 * default typing is never enabled — the envelope carries the controlled type
		 * metadata instead.
		 * @param customizer the customizer
		 * @return this builder
		 */
		public Builder objectMapperCustomizer(Consumer<ObjectMapper> customizer) {
			if (customizer == null) {
				throw new IllegalArgumentException("customizer must not be null");
			}
			this.objectMapperCustomizer = customizer;
			return this;
		}

		/**
		 * Open an explicit format-migration window ("old format read-only + new format
		 * write"). The policy write version must equal {@link #FORMAT_VERSION
		 * FORMAT_VERSION} — this build always writes its own format; widening reads
		 * beyond that is the documented migration, never a silent guess.
		 * @param migrationPolicy the policy, must not be null
		 * @return this builder
		 */
		public Builder migrationPolicy(SerializerMigrationPolicy migrationPolicy) {
			if (migrationPolicy == null) {
				throw new IllegalArgumentException("migration policy must not be null");
			}
			if (migrationPolicy.getWriteVersion() != FORMAT_VERSION) {
				throw new IllegalArgumentException("migration policy write version " + migrationPolicy.getWriteVersion()
						+ " does not match the format version " + FORMAT_VERSION + " written by this build");
			}
			this.migrationPolicy = migrationPolicy;
			return this;
		}

		/**
		 * Build the immutable serializer.
		 * @return the serializer
		 */
		public JacksonEasyRedisSerializer build() {
			ObjectMapper objectMapper = new ObjectMapper();
			// Old readers tolerate fields added by newer writers (expand/contract).
			objectMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
			this.objectMapperCustomizer.accept(objectMapper);
			return new JacksonEasyRedisSerializer(objectMapper,
					Collections.unmodifiableList(new ArrayList<>(this.allowedTypePackages)), this.migrationPolicy);
		}

	}

}

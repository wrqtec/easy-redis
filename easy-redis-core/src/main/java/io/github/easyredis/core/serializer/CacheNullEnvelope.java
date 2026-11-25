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

import java.nio.charset.StandardCharsets;

import io.github.easyredis.core.exception.RedisSerializationException;

/**
 * The versioned cache-penetration NULL envelope: {@code {"v":<n>,"s":"<id>","n":true}}.
 * It is distinct from a missing value (no bytes in Redis), from a business empty object
 * ({@code p} payload present) and from the forbidden null inputs of the null contract.
 * The marker is generated as fixed-shape bytes and detected by strict top-level field
 * parsing ({@link Envelopes}) — core carries no JSON dependency.
 *
 * @author Easy Redis contributors
 */
public final class CacheNullEnvelope {

	/**
	 * The envelope field marking a cache NULL.
	 */
	public static final String FIELD_NULL = "n";

	private CacheNullEnvelope() {
	}

	/**
	 * Generate the cache-NULL envelope bytes for a serializer.
	 * @param formatVersion the envelope format version
	 * @param serializerId the serializer id embedded in the envelope
	 * @return the envelope bytes (ASCII JSON)
	 */
	public static byte[] envelope(int formatVersion, String serializerId) {
		if (serializerId == null || serializerId.isEmpty()) {
			throw new IllegalArgumentException("serializerId must not be null or empty");
		}
		String json = "{\"" + Serializers.FIELD_VERSION + "\":" + formatVersion + ",\"" + Serializers.FIELD_SERIALIZER
				+ "\":\"" + serializerId + "\",\"" + FIELD_NULL + "\":true}";
		return json.getBytes(StandardCharsets.US_ASCII);
	}

	/**
	 * Detect whether stored bytes are a cache-NULL envelope. Detection parses the
	 * top-level fields with {@link Envelopes} and requires the exact shape
	 * {@code {"v":<int>,"s":"<id>","n":true}} — a payload field ({@code t}/{@code p}) or
	 * a business object containing an {@code "n"} member can never be mistaken for the
	 * marker.
	 * @param bytes the stored bytes; null or empty returns false
	 * @return true when the bytes carry the cache-NULL marker
	 */
	public static boolean isCacheNull(byte[] bytes) {
		if (bytes == null || bytes.length == 0) {
			return false;
		}
		final java.util.LinkedHashMap<String, String> fields;
		try {
			fields = Envelopes.topLevelFields(bytes);
		}
		catch (RedisSerializationException ex) {
			return false;
		}
		return fields.size() == 3 && Envelopes.asInt(fields.get(Serializers.FIELD_VERSION)) != null
				&& fields.get(Serializers.FIELD_SERIALIZER) != null && Envelopes.isTrue(fields.get(FIELD_NULL));
	}

}

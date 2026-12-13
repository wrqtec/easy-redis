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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

import io.github.easyredis.core.exception.RedisSerializationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Fastjson2-specific tests: golden envelope fixtures and the AutoType guarantees.
 *
 * @author Easy Redis contributors
 */
class Fastjson2EasyRedisSerializerTests {

	private final Fastjson2EasyRedisSerializer serializer = Fastjson2EasyRedisSerializer.builder()
		.allowedTypePackages("java.lang", "java.util", "io.github.easyredis.core.serializer")
		.build();

	@Test
	void goldenV1StringFixtureMatchesWriterExactly() {
		assertThat(this.serializer.serialize("hello")).containsExactly(fixture("string.envelopeBase64"));
	}

	@Test
	void goldenV1StringFixtureRestoresOriginalValue() {
		String value = this.serializer.deserializeSelfDescribing(fixture("string.envelopeBase64"));
		assertThat(value).isEqualTo("hello");
	}

	@Test
	void goldenV1EmptyMapFixtureMatchesWriterExactly() {
		assertThat(this.serializer.serialize(new LinkedHashMap<String, Object>()))
			.containsExactly(fixture("emptyMap.envelopeBase64"));
	}

	@Test
	void goldenV1EmptyMapFixtureRestoresOriginalValue() {
		Object value = this.serializer.deserializeSelfDescribing(fixture("emptyMap.envelopeBase64"));
		assertThat(value).isInstanceOf(LinkedHashMap.class);
		assertThat((Map<?, ?>) value).isEmpty();
	}

	@Test
	void typedReadNeedsNoWhitelist() {
		Fastjson2EasyRedisSerializer typedOnly = Fastjson2EasyRedisSerializer.builder().build();
		byte[] bytes = typedOnly.serialize(42L);
		Long value = typedOnly.deserialize(bytes, Long.class);
		assertThat(value).isEqualTo(42L);
	}

	@Test
	void selfDescribingReadDisabledWithoutWhitelist() {
		Fastjson2EasyRedisSerializer typedOnly = Fastjson2EasyRedisSerializer.builder().build();
		byte[] bytes = typedOnly.serialize("hello");
		assertThatThrownBy(() -> typedOnly.deserializeSelfDescribing(bytes))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("whitelist");
	}

	@Test
	@SuppressWarnings("unchecked")
	void autoTypeDirectivesAreNeverHonored() {
		byte[] forged = ("{\"v\":1,\"s\":\"fastjson2\",\"t\":\"java.util.HashMap\","
				+ "\"p\":{\"@type\":\"java.lang.Runtime\",\"x\":1}}")
			.getBytes(StandardCharsets.UTF_8);
		Object value = this.serializer.deserializeSelfDescribing(forged);
		assertThat(value).isInstanceOf(Map.class);
		assertThat((Map<String, Object>) value).containsKey("@type");
	}

	private static byte[] fixture(String key) {
		Properties properties = new Properties();
		try (InputStream input = Fastjson2EasyRedisSerializerTests.class
			.getResourceAsStream("/compatibility/serializer-v1.properties")) {
			assertThat(input).as("Fastjson2 v1 compatibility fixture").isNotNull();
			properties.load(input);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return Base64.getDecoder().decode(properties.getProperty(key));
	}

}

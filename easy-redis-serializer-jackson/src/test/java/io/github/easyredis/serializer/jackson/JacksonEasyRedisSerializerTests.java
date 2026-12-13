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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.TypeRef;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Golden-fixture and contract tests for the Jackson serializer. The fixture bytes are
 * pinned literals: any accidental format change breaks these tests.
 *
 * @author Easy Redis contributors
 */
class JacksonEasyRedisSerializerTests {

	private final JacksonEasyRedisSerializer serializer = JacksonEasyRedisSerializer.builder()
		.allowedTypePackages("java.util", "java.lang")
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
	void typedReadIgnoresTypeMetadataAndNeedsNoWhitelist() {
		JacksonEasyRedisSerializer noWhitelist = JacksonEasyRedisSerializer.builder().build();
		byte[] bytes = noWhitelist.serialize(42L);
		Long value = noWhitelist.deserialize(bytes, Long.class);
		assertThat(value).isEqualTo(42L);
	}

	@Test
	void typedReadSupportsGenericTypeRef() {
		byte[] bytes = this.serializer.serialize(Arrays.asList("a", "b"));
		List<String> value = this.serializer.deserialize(bytes, new TypeRef<List<String>>() {
		}.getType());
		assertThat(value).containsExactly("a", "b");
	}

	@Test
	void typedReadHandlesCommonJdkTypes() {
		Map<String, Integer> map = this.serializer.deserialize(
				this.serializer.serialize(Collections.singletonMap("k", 1)), new TypeRef<Map<String, Integer>>() {
				}.getType());
		assertThat(map).containsEntry("k", 1);
		Boolean flag = this.serializer.deserialize(this.serializer.serialize(true), Boolean.class);
		assertThat(flag).isTrue();
	}

	@Test
	void selfDescribingReadResolvesWhitelistedType() {
		byte[] bytes = this.serializer.serialize(Arrays.asList(1, 2));
		Object value = this.serializer.deserializeSelfDescribing(bytes);
		assertThat(value).isInstanceOf(List.class);
		assertThat(value).isEqualTo(Arrays.asList(1, 2));
	}

	@Test
	void untrustedTypeOutsideWhitelistIsRejected() {
		byte[] forged = ("{\"v\":1,\"s\":\"jackson\",\"t\":\"io.github.easyredis.serializer.jackson."
				+ "JacksonEasyRedisSerializerTests\",\"p\":{}}")
			.getBytes(StandardCharsets.UTF_8);
		assertThatThrownBy(() -> this.serializer.deserializeSelfDescribing(forged))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("whitelist");
	}

	@Test
	void unknownFormatVersionIsRejectedNeverGuessed() {
		byte[] future = ("{\"v\":99,\"s\":\"jackson\",\"t\":\"java.lang.String\",\"p\":\"x\"}")
			.getBytes(StandardCharsets.UTF_8);
		assertThatThrownBy(() -> this.serializer.deserialize(future, String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("99");
	}

	@Test
	void foreignSerializerIdIsDetectedAsForbiddenHotSwap() {
		byte[] foreign = ("{\"v\":1,\"s\":\"kryo\",\"t\":\"java.lang.String\",\"p\":\"x\"}")
			.getBytes(StandardCharsets.UTF_8);
		assertThatThrownBy(() -> this.serializer.deserialize(foreign, String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("hot-swapping");
	}

	@Test
	void nullAndEmptyInputsFollowTheFixedContract() {
		assertThatIllegalArgumentException().isThrownBy(() -> this.serializer.serialize(null));
		assertThatIllegalArgumentException().isThrownBy(() -> this.serializer.deserialize(null, String.class));
		assertThatThrownBy(() -> this.serializer.deserialize(new byte[0], String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("corrupt");
	}

	@Test
	void businessEmptyObjectStaysDistinctFromNull() {
		byte[] bytes = this.serializer.serialize(Collections.emptyMap());
		Map<?, ?> value = this.serializer.deserialize(bytes, Map.class);
		assertThat(value).isNotNull().isEmpty();
	}

	@Test
	void missingPayloadIsRejected() {
		byte[] broken = ("{\"v\":1,\"s\":\"jackson\",\"t\":\"java.lang.String\"}").getBytes(StandardCharsets.UTF_8);
		assertThatThrownBy(() -> this.serializer.deserialize(broken, String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("payload");
	}

	private static byte[] fixture(String key) {
		Properties properties = new Properties();
		try (InputStream input = JacksonEasyRedisSerializerTests.class
			.getResourceAsStream("/compatibility/serializer-v1.properties")) {
			assertThat(input).as("Jackson v1 compatibility fixture").isNotNull();
			properties.load(input);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return Base64.getDecoder().decode(properties.getProperty(key));
	}

}

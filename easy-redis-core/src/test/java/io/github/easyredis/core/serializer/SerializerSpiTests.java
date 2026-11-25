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
import java.nio.charset.StandardCharsets;
import java.util.List;

import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.exception.SerializerCapabilityException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * @author Easy Redis contributors
 */
class SerializerSpiTests {

	@Test
	void typeRefCapturesParameterizedType() {
		TypeRef<List<String>> ref = new TypeRef<List<String>>() {
		};
		assertThat(ref.getType().getTypeName()).isEqualTo("java.util.List<java.lang.String>");
	}

	@Test
	void typeRefCapturesPlainClass() {
		TypeRef<String> ref = new TypeRef<String>() {
		};
		assertThat(ref.getType()).isEqualTo(String.class);
	}

	@Test
	void requireSelfDescribingNarrowsCapableSerializer() {
		SelfDescribingRedisSerializer serializer = new FakeSelfDescribingSerializer();
		assertThat(Serializers.requireSelfDescribing(serializer)).isSameAs(serializer);
	}

	@Test
	void requireSelfDescribingRejectsIncapableSerializerFailFast() {
		EasyRedisSerializer plain = new FakePlainSerializer();
		assertThatThrownBy(() -> Serializers.requireSelfDescribing(plain))
			.isInstanceOf(SerializerCapabilityException.class)
			.hasMessageContaining("fake")
			.hasMessageContaining("type-less");
	}

	@Test
	void nullAndEmptyBytesFollowTheFixedContract() {
		assertThatIllegalArgumentException().isThrownBy(() -> Serializers.requireNonEmpty(null));
		assertThatThrownBy(() -> Serializers.requireNonEmpty(new byte[0]))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("corrupt");
		assertThat(Serializers.requireNonEmpty(new byte[] { 1 })).containsExactly((byte) 1);
	}

	@Test
	void nullValueIsRejectedBeforeSerialization() {
		assertThatIllegalArgumentException().isThrownBy(() -> Serializers.requireValue(null));
		assertThat(Serializers.requireValue("v")).isEqualTo("v");
	}

	private static final class FakePlainSerializer implements EasyRedisSerializer {

		@Override
		public String serializerId() {
			return "fake";
		}

		@Override
		public byte[] serialize(Object obj) {
			return String.valueOf(obj).getBytes(StandardCharsets.UTF_8);
		}

		@Override
		public <T> T deserialize(byte[] bytes, Type type) {
			throw new UnsupportedOperationException();
		}

	}

	private static final class FakeSelfDescribingSerializer implements SelfDescribingRedisSerializer {

		@Override
		public String serializerId() {
			return "fake-self";
		}

		@Override
		public byte[] serialize(Object obj) {
			return new byte[] { 1 };
		}

		@Override
		public <T> T deserialize(byte[] bytes, Type type) {
			throw new UnsupportedOperationException();
		}

		@Override
		public <T> T deserializeSelfDescribing(byte[] bytes) {
			throw new UnsupportedOperationException();
		}

	}

}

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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.github.easyredis.core.exception.RedisSerializationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Shared serializer contract, executed by every {@code EasyRedisSerializer}
 * implementation module (Jackson, Fastjson2, Kryo) via the core test-jar. If a behavior
 * is not pinned here, implementations will silently diverge.
 *
 * <p>
 * Subclasses provide a fully configured serializer whose self-describing whitelist covers
 * at least {@code java.lang}, {@code java.util} and the package of {@link ContractBean},
 * plus whatever registration the implementation requires (e.g. Kryo class registration).
 *
 * @author Easy Redis contributors
 */
public abstract class AbstractSerializerContractTests {

	/**
	 * Create the serializer under test, configured with a whitelist covering
	 * {@code java.lang}, {@code java.util} and the {@link ContractBean} package.
	 * @return the serializer, fully configured for both typed and self-describing reads
	 */
	protected abstract SelfDescribingRedisSerializer createSerializer();

	/**
	 * The serializer id written into every envelope by the implementation under test.
	 * @return the serializer id, e.g. {@code "jackson"}
	 */
	protected abstract String serializerId();

	@Test
	void roundTripString() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] bytes = serializer.serialize("hello");
		String value = serializer.deserialize(bytes, String.class);
		assertThat(value).isEqualTo("hello");
	}

	@Test
	void roundTripLong() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] bytes = serializer.serialize(42L);
		Long value = serializer.deserialize(bytes, Long.class);
		assertThat(value).isEqualTo(42L);
	}

	@Test
	void roundTripStringList() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		List<String> source = new ArrayList<>(Arrays.asList("a", "b"));
		List<String> value = serializer.deserialize(serializer.serialize(source), List.class);
		assertThat(value).containsExactly("a", "b");
	}

	@Test
	void roundTripStringIntegerMap() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		Map<String, Integer> source = new LinkedHashMap<>();
		source.put("k", 1);
		Map<String, Integer> value = serializer.deserialize(serializer.serialize(source), Map.class);
		assertThat(value).containsEntry("k", 1);
	}

	@Test
	void roundTripBean() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		ContractBean source = new ContractBean("alpha", 7);
		ContractBean value = serializer.deserialize(serializer.serialize(source), ContractBean.class);
		assertThat(value).isEqualTo(source);
	}

	@Test
	void typedReadSupportsGenericTypeRef() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] bytes = serializer.serialize(new ArrayList<>(Arrays.asList("a", "b")));
		List<String> value = serializer.deserialize(bytes, new TypeRef<List<String>>() {
		}.getType());
		assertThat(value).containsExactly("a", "b");
	}

	@Test
	void selfDescribingReadReturnsBeanRuntimeType() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		ContractBean source = new ContractBean("beta", 3);
		Object value = serializer.deserializeSelfDescribing(serializer.serialize(source));
		assertThat(value).isInstanceOf(ContractBean.class).isEqualTo(source);
	}

	@Test
	void selfDescribingReadReturnsJdkListRuntimeType() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] bytes = serializer.serialize(new ArrayList<>(Arrays.asList(1, 2)));
		Object value = serializer.deserializeSelfDescribing(bytes);
		assertThat(value).isInstanceOf(List.class).isEqualTo(Arrays.asList(1, 2));
	}

	@Test
	void forgedTypeOutsideWhitelistIsRejected() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] forged = envelope(1, serializerId(), "java.io.File", "\"x\"");
		assertThatThrownBy(() -> serializer.deserializeSelfDescribing(forged))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("whitelist");
	}

	@Test
	void unknownFormatVersionIsRejectedNeverGuessed() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] future = envelope(99, serializerId(), "java.lang.String", "\"x\"");
		assertThatThrownBy(() -> serializer.deserialize(future, String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("99");
	}

	@Test
	void foreignSerializerIdIsDetectedAsForbiddenHotSwap() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] foreign = envelope(1, "some-other-serializer", "java.lang.String", "\"x\"");
		assertThatThrownBy(() -> serializer.deserialize(foreign, String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("hot-swapping");
	}

	@Test
	void nullAndEmptyInputsFollowTheFixedContract() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		assertThatIllegalArgumentException().isThrownBy(() -> serializer.serialize(null));
		assertThatIllegalArgumentException().isThrownBy(() -> serializer.deserialize(null, String.class));
		assertThatThrownBy(() -> serializer.deserialize(new byte[0], String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("corrupt");
	}

	@Test
	void missingPayloadIsRejected() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] broken = ("{\"v\":1,\"s\":\"" + serializerId() + "\",\"t\":\"java.lang.String\"}")
			.getBytes(StandardCharsets.UTF_8);
		assertThatThrownBy(() -> serializer.deserialize(broken, String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("payload");
	}

	@Test
	void businessEmptyObjectStaysDistinctFromNull() {
		SelfDescribingRedisSerializer serializer = createSerializer();
		byte[] bytes = serializer.serialize(new LinkedHashMap<String, Object>());
		Map<String, Object> value = serializer.deserialize(bytes, Map.class);
		assertThat(value).isNotNull().isEmpty();
	}

	private static byte[] envelope(int version, String serializerId, String type, String payload) {
		return ("{\"v\":" + version + ",\"s\":\"" + serializerId + "\",\"t\":\"" + type + "\",\"p\":" + payload + "}")
			.getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * Simple bean shared by all serializer contract runs: public no-arg constructor and
	 * getter/setter pairs so JSON and reflection-based implementations behave alike.
	 */
	public static final class ContractBean {

		private String name;

		private int age;

		public ContractBean() {
		}

		public ContractBean(String name, int age) {
			this.name = name;
			this.age = age;
		}

		public String getName() {
			return this.name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public int getAge() {
			return this.age;
		}

		public void setAge(int age) {
			this.age = age;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof ContractBean)) {
				return false;
			}
			ContractBean other = (ContractBean) obj;
			return Objects.equals(this.name, other.name) && this.age == other.age;
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.name, this.age);
		}

		@Override
		public String toString() {
			return "ContractBean[name=" + this.name + ", age=" + this.age + "]";
		}

	}

}

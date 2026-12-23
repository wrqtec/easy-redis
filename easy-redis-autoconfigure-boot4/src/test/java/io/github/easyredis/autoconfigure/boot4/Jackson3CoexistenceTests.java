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
package io.github.easyredis.autoconfigure.boot4;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.easyredis.serializer.jackson.JacksonEasyRedisSerializer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that Boot 4's Jackson 3 runtime can coexist with the existing Jackson 2
 * serializer without changing its stored envelope contract.
 */
class Jackson3CoexistenceTests {

	private static final String PAYLOAD_TYPE = Payload.class.getName();

	private final JacksonEasyRedisSerializer serializer = JacksonEasyRedisSerializer.builder()
		.allowedTypePackages(getClass().getPackageName())
		.objectMapperCustomizer(this::customize)
		.build();

	@Test
	void jackson2EnvelopeRemainsByteIdenticalWithJackson3Present() {
		byte[] bytes = this.serializer.serialize(new Payload("boot4", List.of(1, 2, 3), true));
		String expected = "{\"v\":1,\"s\":\"jackson\",\"t\":\"" + PAYLOAD_TYPE
				+ "\",\"p\":{\"name\":\"boot4\",\"ids\":[1,2,3],\"active\":true}}";

		assertThat(bytes).isEqualTo(expected.getBytes(StandardCharsets.UTF_8));
		assertThat((Object) this.serializer.deserialize(bytes, Payload.class))
			.isEqualTo(new Payload("boot4", List.of(1, 2, 3), true));
		assertThat((Object) this.serializer.deserializeSelfDescribing(bytes))
			.isEqualTo(new Payload("boot4", List.of(1, 2, 3), true));
		assertThat(new tools.jackson.databind.ObjectMapper().readTree(bytes).get("s").asText()).isEqualTo("jackson");
	}

	@Test
	void jackson2AndJackson3MappersCanBeCustomizedIndependently() throws Exception {
		ObjectMapper jackson2 = JsonMapper.builder()
			.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
			.build();
		tools.jackson.databind.ObjectMapper jackson3 = tools.jackson.databind.json.JsonMapper.builder()
			.configure(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
			.build();

		assertThat(jackson2.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)).isFalse();
		assertThat(jackson3.isEnabled(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES))
			.isFalse();
		assertThat(jackson2.writeValueAsString(new Payload("a", List.of(1), false)))
			.isEqualTo(jackson3.writeValueAsString(new Payload("a", List.of(1), false)));
		assertThat(jackson3.readValue(jackson2.writeValueAsBytes(new Payload("b", List.of(2), true)), Payload.class))
			.isEqualTo(new Payload("b", List.of(2), true));
	}

	private void customize(ObjectMapper mapper) {
		mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
	}

	record Payload(String name, List<Integer> ids, boolean active) {
	}

}

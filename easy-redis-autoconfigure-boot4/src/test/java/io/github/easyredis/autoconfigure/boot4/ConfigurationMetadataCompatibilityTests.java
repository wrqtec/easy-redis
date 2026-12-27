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

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigurationMetadataCompatibilityTests {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final Path GENERATED_METADATA = Paths.get("target", "classes", "META-INF",
			"spring-configuration-metadata.json");

	private static final String BASELINE_RESOURCE = "/compatibility/configuration-metadata-v1.json";

	@Test
	void mergedMetadataMatchesV1Baseline() throws Exception {
		assertThat(GENERATED_METADATA).isRegularFile();
		JsonNode actual;
		try (InputStream input = Files.newInputStream(GENERATED_METADATA)) {
			actual = normalizeMetadata(MAPPER.readTree(input));
		}
		JsonNode expected;
		try (InputStream input = ConfigurationMetadataCompatibilityTests.class.getResourceAsStream(BASELINE_RESOURCE)) {
			assertThat(input).as("metadata baseline " + BASELINE_RESOURCE).isNotNull();
			expected = MAPPER.readTree(input);
		}

		assertThat(actual)
			.as("Merged configuration metadata differs from " + BASELINE_RESOURCE
					+ "; review the contract change and deliberately update the fixture")
			.isEqualTo(expected);
	}

	private static JsonNode normalizeMetadata(JsonNode metadata) {
		ObjectNode normalized = MAPPER.createObjectNode();
		for (String section : Arrays.asList("groups", "properties", "hints")) {
			assertThat(metadata.path(section).isArray()).as("metadata section " + section).isTrue();
			normalized.set(section, normalizeArray(metadata.path(section)));
		}
		return normalized;
	}

	private static JsonNode normalizeNode(JsonNode node) {
		if (node.isObject()) {
			Map<String, JsonNode> sortedFields = new TreeMap<>();
			Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
			while (fields.hasNext()) {
				Map.Entry<String, JsonNode> field = fields.next();
				if (!"description".equals(field.getKey())) {
					sortedFields.put(field.getKey(), normalizeNode(field.getValue()));
				}
			}
			ObjectNode normalized = MAPPER.createObjectNode();
			sortedFields.forEach((name, value) -> normalized.set(name, value));
			return normalized;
		}
		if (node.isArray()) {
			return normalizeArray(node);
		}
		return node;
	}

	private static ArrayNode normalizeArray(JsonNode array) {
		List<JsonNode> entries = new ArrayList<>();
		array.forEach((entry) -> entries.add(normalizeNode(entry)));
		entries.sort((left, right) -> sortKey(left).compareTo(sortKey(right)));
		ArrayNode normalized = MAPPER.createArrayNode();
		entries.forEach(normalized::add);
		return normalized;
	}

	private static String sortKey(JsonNode node) {
		if (node.has("name")) {
			return "name:" + node.path("name").asText();
		}
		if (node.has("value")) {
			return "value:" + node.path("value").asText();
		}
		return node.toString();
	}

}

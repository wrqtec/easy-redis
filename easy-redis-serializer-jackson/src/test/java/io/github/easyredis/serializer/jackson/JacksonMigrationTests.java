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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.SerializerMigrationListener;
import io.github.easyredis.core.serializer.SerializerMigrationPolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Format-migration tests: a widened read whitelist reads documented future formats,
 * legacy reads are observable, and a build without the new format in its whitelist
 * rejects it — rolling back to such a build is forbidden once new-format data exists.
 *
 * @author Easy Redis contributors
 */
class JacksonMigrationTests {

	private static final String V2_ENVELOPE = "{\"v\":2,\"s\":\"jackson\",\"t\":\"java.lang.String\",\"p\":\"hello\"}";

	@Test
	void migrationPolicyWriteVersionMustMatchThisBuild() {
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		readVersions.add(2);
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.migrating(2, readVersions, null);
		assertThatThrownBy(() -> JacksonEasyRedisSerializer.builder().migrationPolicy(policy))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("does not match the format version");
	}

	@Test
	void widenedReadWhitelistAcceptsDocumentedNewerFormats() {
		List<String> events = new ArrayList<>();
		SerializerMigrationListener listener = new SerializerMigrationListener() {
			@Override
			public void onLegacyFormatRead(String serializerId, int formatVersion) {
				events.add("legacy:" + formatVersion);
			}
		};
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		readVersions.add(2);
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.migrating(1, readVersions, listener);
		JacksonEasyRedisSerializer serializer = JacksonEasyRedisSerializer.builder()
			.allowedTypePackages("java.lang")
			.migrationPolicy(policy)
			.build();
		String value = serializer.deserialize(V2_ENVELOPE.getBytes(StandardCharsets.UTF_8), String.class);
		assertThat(value).isEqualTo("hello");
		assertThat(events).containsExactly("legacy:2");
	}

	@Test
	void rollbackTargetWithoutTheNewFormatRejectsItExplicitly() {
		JacksonEasyRedisSerializer serializer = JacksonEasyRedisSerializer.builder()
			.allowedTypePackages("java.lang")
			.build();
		assertThatThrownBy(() -> serializer.deserialize(V2_ENVELOPE.getBytes(StandardCharsets.UTF_8), String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("not in the read whitelist");
	}

}

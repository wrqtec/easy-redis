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

import java.nio.charset.StandardCharsets;
import java.util.SortedSet;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.SerializerMigrationPolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Format-migration tests for the Fastjson2 serializer, mirroring the Jackson migration
 * contract: every implementation joins the same expand-contract migration window.
 *
 * @author Easy Redis contributors
 */
class Fastjson2MigrationTests {

	private static final String V2_ENVELOPE = "{\"v\":2,\"s\":\"fastjson2\",\"t\":\"java.lang.String\",\"p\":\"hello\"}";

	@Test
	void migrationPolicyWriteVersionMustMatchThisBuild() {
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		readVersions.add(2);
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.migrating(2, readVersions, null);
		assertThatThrownBy(() -> Fastjson2EasyRedisSerializer.builder().migrationPolicy(policy))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("does not match the format version");
	}

	@Test
	void widenedReadWhitelistAcceptsDocumentedNewerFormats() {
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		readVersions.add(2);
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.migrating(1, readVersions, null);
		Fastjson2EasyRedisSerializer serializer = Fastjson2EasyRedisSerializer.builder()
			.allowedTypePackages("java.lang")
			.migrationPolicy(policy)
			.build();
		String value = serializer.deserialize(V2_ENVELOPE.getBytes(StandardCharsets.UTF_8), String.class);
		assertThat(value).isEqualTo("hello");
	}

	@Test
	void rollbackTargetWithoutTheNewFormatRejectsItExplicitly() {
		Fastjson2EasyRedisSerializer serializer = Fastjson2EasyRedisSerializer.builder()
			.allowedTypePackages("java.lang")
			.build();
		assertThatThrownBy(() -> serializer.deserialize(V2_ENVELOPE.getBytes(StandardCharsets.UTF_8), String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("not in the read whitelist");
	}

}

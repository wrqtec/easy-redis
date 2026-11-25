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
package io.github.easyredis.serializer.kryo;

import java.util.SortedSet;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.SerializerMigrationPolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Format-migration tests for the Kryo serializer, mirroring the Jackson migration
 * contract: every implementation joins the same expand-contract migration window.
 *
 * @author Easy Redis contributors
 */
class KryoMigrationTests {

	@Test
	void migrationPolicyWriteVersionMustMatchThisBuild() {
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		readVersions.add(2);
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.migrating(2, readVersions, null);
		assertThatThrownBy(() -> KryoEasyRedisSerializer.builder().migrationPolicy(policy))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("does not match the format version");
	}

	@Test
	void widenedReadWhitelistAcceptsDocumentedNewerFormats() {
		String v2Envelope = v2Envelope();
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		readVersions.add(2);
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.migrating(1, readVersions, null);
		KryoEasyRedisSerializer serializer = KryoEasyRedisSerializer.builder()
			.allowedTypePackages("java.lang")
			.migrationPolicy(policy)
			.build();
		String value = serializer.deserialize(v2Envelope.getBytes(java.nio.charset.StandardCharsets.UTF_8),
				String.class);
		assertThat(value).isEqualTo("hello");
	}

	@Test
	void rollbackTargetWithoutTheNewFormatRejectsItExplicitly() {
		KryoEasyRedisSerializer serializer = KryoEasyRedisSerializer.builder().allowedTypePackages("java.lang").build();
		assertThatThrownBy(() -> serializer.deserialize(v2Envelope().getBytes(java.nio.charset.StandardCharsets.UTF_8),
				String.class))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("not in the read whitelist");
	}

	/**
	 * Synthesize a version-2 envelope by round-tripping a real value and rewriting the
	 * version field, so the base64 payload is always genuine Kryo bytes.
	 */
	private static String v2Envelope() {
		KryoEasyRedisSerializer writer = KryoEasyRedisSerializer.builder().allowedTypePackages("java.lang").build();
		String v1 = new String(writer.serialize("hello"), java.nio.charset.StandardCharsets.UTF_8);
		return v1.replace("\"v\":1", "\"v\":2");
	}

}

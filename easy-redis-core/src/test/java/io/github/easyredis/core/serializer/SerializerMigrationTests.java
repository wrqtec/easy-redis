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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.SortedSet;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.RedisSerializationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link SerializerMigrationPolicy} and {@link CacheNullEnvelope}.
 *
 * @author Easy Redis contributors
 */
class SerializerMigrationTests {

	@Test
	void strictPolicyReadsOnlyItsOwnVersion() {
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.strict(1);
		policy.checkReadable("jackson", 1);
		assertThatThrownBy(() -> policy.checkReadable("jackson", 2)).isInstanceOf(RedisSerializationException.class)
			.extracting("errorCode")
			.isEqualTo(EasyRedisErrorCode.SERIALIZATION_UNSUPPORTED);
	}

	@Test
	void migrationWhitelistMustContainTheWriteVersion() {
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		assertThatThrownBy(() -> SerializerMigrationPolicy.migrating(2, readVersions, null))
			.isInstanceOf(EasyRedisConfigurationException.class)
			.hasMessageContaining("must contain the write version");
	}

	@Test
	void legacyReadsAreReportedForMigrationMetrics() {
		List<String> events = new ArrayList<>();
		SerializerMigrationListener listener = new SerializerMigrationListener() {
			@Override
			public void onLegacyFormatRead(String serializerId, int formatVersion) {
				events.add("legacy:" + serializerId + ":" + formatVersion);
			}

			@Override
			public void onRejectedFormat(String serializerId, int formatVersion) {
				events.add("rejected:" + serializerId + ":" + formatVersion);
			}
		};
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		readVersions.add(2);
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.migrating(2, readVersions, listener);
		policy.checkReadable("jackson", 1);
		policy.checkReadable("jackson", 2);
		assertThatThrownBy(() -> policy.checkReadable("jackson", 99)).isInstanceOf(RedisSerializationException.class);
		assertThat(events).containsExactly("legacy:jackson:1", "rejected:jackson:99");
	}

	@Test
	void throwingListenerNeverBreaksReads() {
		SortedSet<Integer> readVersions = new TreeSet<>();
		readVersions.add(1);
		readVersions.add(2);
		SerializerMigrationListener faulty = new SerializerMigrationListener() {
			@Override
			public void onLegacyFormatRead(String serializerId, int formatVersion) {
				throw new IllegalStateException("metrics backend down");
			}
		};
		SerializerMigrationPolicy policy = SerializerMigrationPolicy.migrating(2, readVersions, faulty);
		policy.checkReadable("jackson", 1);
	}

	@Test
	void goldenV1CacheNullFixtureMatchesWriterExactly() {
		assertThat(CacheNullEnvelope.envelope(1, "jackson")).containsExactly(cacheNullFixture());
	}

	@Test
	void goldenV1CacheNullFixtureIsReadDirectly() {
		assertThat(CacheNullEnvelope.isCacheNull(cacheNullFixture())).isTrue();
	}

	@Test
	void cacheNullIsDistinctFromPayloadEnvelopesAndEmptyInputs() {
		assertThat(CacheNullEnvelope.isCacheNull("{\"v\":1,\"s\":\"jackson\",\"t\":\"java.lang.String\",\"p\":\"x\"}"
			.getBytes(java.nio.charset.StandardCharsets.UTF_8))).isFalse();
		assertThat(CacheNullEnvelope.isCacheNull("{\"v\":1,\"s\":\"jackson\",\"t\":\"java.util.Map\",\"p\":{}}"
			.getBytes(java.nio.charset.StandardCharsets.UTF_8))).isFalse();
		assertThat(CacheNullEnvelope.isCacheNull(null)).isFalse();
		assertThat(CacheNullEnvelope.isCacheNull(new byte[0])).isFalse();
	}

	@Test
	void cacheNullEnvelopeRejectsBlankSerializerId() {
		assertThatThrownBy(() -> CacheNullEnvelope.envelope(1, "")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void payloadCarryingTheNullMarkerShapeIsNeverMistakenForCacheNull() {
		// business payload with a boolean field literally named n (B-1 regression)
		assertThat(
				CacheNullEnvelope.isCacheNull("{\"v\":1,\"s\":\"jackson\",\"t\":\"com.acme.Flags\",\"p\":{\"n\":true}}"
					.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
			.isFalse();
		// string payload embedding the marker text
		assertThat(CacheNullEnvelope.isCacheNull(("{\"v\":1,\"s\":\"jackson\",\"t\":\"java.lang.String\","
				+ "\"p\":\"{\\\"v\\\":1,\\\"s\\\":\\\"x\\\",\\\"n\\\":true}\"}")
			.getBytes(java.nio.charset.StandardCharsets.UTF_8))).isFalse();
		// extra top-level field means it is not the cache-null shape either
		assertThat(CacheNullEnvelope.isCacheNull(
				"{\"v\":1,\"s\":\"jackson\",\"n\":true,\"t\":\"x\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
			.isFalse();
		// n present but false
		assertThat(CacheNullEnvelope
			.isCacheNull("{\"v\":1,\"s\":\"jackson\",\"n\":false}".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
			.isFalse();
	}

	private static byte[] cacheNullFixture() {
		Properties properties = new Properties();
		try (InputStream input = SerializerMigrationTests.class
			.getResourceAsStream("/compatibility/cache-null-v1.properties")) {
			assertThat(input).as("CacheNull v1 compatibility fixture").isNotNull();
			properties.load(input);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return Base64.getDecoder().decode(properties.getProperty("envelopeBase64"));
	}

}

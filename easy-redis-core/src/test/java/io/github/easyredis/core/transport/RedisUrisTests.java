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
package io.github.easyredis.core.transport;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import io.lettuce.core.RedisURI;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;
import io.github.easyredis.core.config.TlsSettings;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link RedisUris}.
 *
 * @author Easy Redis contributors
 */
class RedisUrisTests {

	private static EasyRedisInstanceConfig.Builder standalone() {
		return EasyRedisInstanceConfig.builder("cache", RedisMode.STANDALONE)
			.nodes(Arrays.asList(RedisNodeAddress.of("redis.internal", 6380)));
	}

	@Test
	void standaloneUriCarriesDatabaseCredentialsAndTimeout() {
		EasyRedisInstanceConfig config = standalone().database(3)
			.credentials(Credentials.of("svc-cache", "s3cret".toCharArray()))
			.commandTimeout(Duration.ofMillis(1500))
			.build();
		List<RedisURI> uris = RedisUris.dataUris(config);
		assertThat(uris).hasSize(1);
		RedisURI uri = uris.get(0);
		assertThat(uri.getHost()).isEqualTo("redis.internal");
		assertThat(uri.getPort()).isEqualTo(6380);
		assertThat(uri.getDatabase()).isEqualTo(3);
		RedisUriCredentialsAssertions.assertCredentials(uri, "svc-cache", "s3cret".toCharArray());
		assertThat(uri.getTimeout()).isEqualTo(Duration.ofMillis(1500));
		assertThat(uri.isSsl()).isFalse();
	}

	@Test
	void tlsEnablesSslAndHostnameVerificationByDefault() {
		EasyRedisInstanceConfig config = standalone().tls(TlsSettings.of(true, true)).build();
		RedisURI uri = RedisUris.dataUris(config).get(0);
		assertThat(uri.isSsl()).isTrue();
		assertThat(uri.isVerifyPeer()).isTrue();
	}

	@Test
	void tlsHostnameVerificationCanBeDisabledExplicitly() {
		EasyRedisInstanceConfig config = standalone().tls(TlsSettings.of(true, false)).build();
		RedisURI uri = RedisUris.dataUris(config).get(0);
		assertThat(uri.isSsl()).isTrue();
		assertThat(uri.isVerifyPeer()).isFalse();
	}

	@Test
	void masterReplicaKeepsAllNodes() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("orders", RedisMode.MASTER_REPLICA)
			.nodes(Arrays.asList(RedisNodeAddress.of("m.internal", 6379), RedisNodeAddress.of("r.internal", 6379)))
			.build();
		List<RedisURI> uris = RedisUris.dataUris(config);
		assertThat(uris).extracting(RedisURI::getHost).containsExactly("m.internal", "r.internal");
	}

	@Test
	void sentinelUriSeparatesBusinessAndSentinelCredentials() {
		SentinelSettings sentinel = SentinelSettings.of(
				"mymaster", Arrays.asList(RedisNodeAddress.of("s1.internal", 26379),
						RedisNodeAddress.of("s2.internal", 26379), RedisNodeAddress.of("s3.internal", 26379)),
				Credentials.of(null, "sentinel-pw".toCharArray()));
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("orders", RedisMode.SENTINEL)
			.sentinel(sentinel)
			.credentials(Credentials.of("svc-orders", "data-pw".toCharArray()))
			.commandTimeout(Duration.ofMillis(1700))
			.database(5)
			.build();

		RedisURI uri = RedisUris.sentinelUri(config);
		assertThat(uri.getSentinelMasterId()).isEqualTo("mymaster");
		assertThat(uri.getSentinels()).hasSize(3)
			.extracting(RedisURI::getHost)
			.containsExactly("s1.internal", "s2.internal", "s3.internal");
		// business credentials authenticate against data nodes
		RedisUriCredentialsAssertions.assertCredentials(uri, "svc-orders", "data-pw".toCharArray());
		// sentinel credentials only against the sentinels
		assertThat(uri.getSentinels()).allSatisfy(node -> {
			RedisUriCredentialsAssertions.assertCredentials(node, null, "sentinel-pw".toCharArray());
			assertThat(node.getTimeout()).isEqualTo(Duration.ofMillis(1700));
		});
		assertThat(uri.getTimeout()).isEqualTo(Duration.ofMillis(1700));
		assertThat(uri.getDatabase()).isEqualTo(5);
	}

	@Test
	void clusterUrisPinDatabaseZero() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("cluster-cache", RedisMode.CLUSTER)
			.nodes(Arrays.asList(RedisNodeAddress.of("c1.internal", 6379), RedisNodeAddress.of("c2.internal", 6379)))
			.build();
		List<RedisURI> uris = RedisUris.dataUris(config);
		assertThat(uris).hasSize(2).allSatisfy(uri -> assertThat(uri.getDatabase()).isZero());
	}

}

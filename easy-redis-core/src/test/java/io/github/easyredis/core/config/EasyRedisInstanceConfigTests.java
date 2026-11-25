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
package io.github.easyredis.core.config;

import java.time.Duration;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link EasyRedisInstanceConfig} mode invariants (ER-100/ER-101).
 */
class EasyRedisInstanceConfigTests {

	private static EasyRedisInstanceConfig.Builder standalone(String name) {
		return EasyRedisInstanceConfig.builder(name, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("redis.internal", 6379)));
	}

	@Test
	void buildsStandaloneWithDefaults() {
		EasyRedisInstanceConfig config = standalone("cache").build();
		assertThat(config.getDatabase()).isZero();
		assertThat(config.getReadPreference()).isEqualTo(ReadPreference.MASTER);
		assertThat(config.getCapacity().getMaxInFlight()).isEqualTo(CapacitySettings.DEFAULT_MAX_IN_FLIGHT);
		assertThat(config.getPool().getMaxActive()).isEqualTo(PoolSettings.DEFAULT_MAX_ACTIVE);
		assertThat(config.getTls().isEnabled()).isFalse();
		assertThat(config.getConnectTimeout()).isPositive();
		assertThat(config.getCommandTimeout()).isEqualTo(Duration.ofSeconds(3));
	}

	@Test
	void rejectsMissingNodesWithStableCode() {
		assertThatThrownBy(() -> EasyRedisInstanceConfig.builder("cache", RedisMode.STANDALONE).build())
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_NO_NODES))
			.hasMessageContaining("never assumes localhost");
	}

	@Test
	void rejectsNonZeroDatabaseInClusterMode() {
		assertThatThrownBy(() -> EasyRedisInstanceConfig.builder("cache", RedisMode.CLUSTER)
			.nodes(Collections.singletonList(RedisNodeAddress.of("c1.internal", 6379)))
			.database(3)
			.build()).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_CLUSTER_DATABASE));
	}

	@Test
	void clusterModeDefaultsClusterSettings() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("cache", RedisMode.CLUSTER)
			.nodes(Collections.singletonList(RedisNodeAddress.of("c1.internal", 6379)))
			.build();
		assertThat(config.getCluster()).isNotNull();
		assertThat(config.getCluster().getMaxRedirects()).isEqualTo(ClusterSettings.DEFAULT_MAX_REDIRECTS);
	}

	@Test
	void rejectsDatabaseAboveFifteen() {
		assertThatThrownBy(() -> standalone("cache").database(16).build())
			.isInstanceOf(EasyRedisConfigurationException.class)
			.hasMessageContaining("between 0 and 15");
	}

	@Test
	void rejectsReplicaReadsInStandaloneMode() {
		assertThatThrownBy(() -> standalone("cache").readPreference(ReadPreference.PREFER_REPLICA).build())
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_READ_PREFERENCE_UNSUPPORTED));
	}

	@Test
	void acceptsReplicaReadsInMasterReplicaMode() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("cache", RedisMode.MASTER_REPLICA)
			.nodes(Collections.singletonList(RedisNodeAddress.of("m.internal", 6379)))
			.readPreference(ReadPreference.REPLICA)
			.build();
		assertThat(config.getReadPreference()).isEqualTo(ReadPreference.REPLICA);
	}

	@Test
	void rejectsSentinelWithoutMaster() {
		assertThatThrownBy(() -> EasyRedisInstanceConfig.builder("cache", RedisMode.SENTINEL).build())
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_SENTINEL_MASTER_REQUIRED));
	}

	@Test
	void buildsSentinelWithSeparateCredentials() {
		SentinelSettings sentinel = SentinelSettings.of("mymaster",
				Collections.singletonList(RedisNodeAddress.of("sentinel.internal", 26379)),
				Credentials.of("sentinel-user", new char[] { 's', '3', 'c' }));
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("cache", RedisMode.SENTINEL)
			.sentinel(sentinel)
			.credentials(Credentials.of("app", new char[] { 'p', 'w' }))
			.build();
		assertThat(config.getSentinel().getMasterId()).isEqualTo("mymaster");
		assertThat(config.getSentinel().getSentinelCredentials().getUsername()).isEqualTo("sentinel-user");
		assertThat(config.getCredentials().getUsername()).isEqualTo("app");
	}

	@Test
	void rejectsNonPositiveTimeouts() {
		assertThatThrownBy(() -> standalone("cache").commandTimeout(Duration.ZERO).build()).isInstanceOfSatisfying(
				EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_TIMEOUT));
		assertThatThrownBy(() -> standalone("cache").connectTimeout(Duration.ofMillis(-1)).build())
			.isInstanceOf(EasyRedisConfigurationException.class);
	}

	@Test
	void nodesListIsImmutable() {
		EasyRedisInstanceConfig config = standalone("cache").build();
		assertThatThrownBy(() -> config.getNodes().add(RedisNodeAddress.of("x", 1)))
			.isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void capacityBuilderRejectsInconsistentBounds() {
		assertThatThrownBy(() -> PoolSettings.builder().minIdle(8).maxIdle(4).build()).isInstanceOfSatisfying(
				EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_CAPACITY));
		assertThatThrownBy(() -> CapacitySettings.builder().maxInFlight(0).build())
			.isInstanceOf(EasyRedisConfigurationException.class);
	}

}

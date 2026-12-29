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

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.ReadFrom;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.cluster.ClusterClientOptions;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.models.partitions.Partitions;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Wiring tests for {@link LettuceConnectionFactory}: constructing a factory never
 * connects to Redis, so client wiring (URIs, options) can be asserted directly.
 *
 * @author Easy Redis contributors
 */
class LettuceConnectionFactoryTests {

	@Test
	void standaloneClientIsBoundToTheDataUriSoPubSubHasATarget() {
		EasyRedisInstanceConfig config = standalone();
		try (LettuceConnectionFactory factory = factory(config)) {
			RedisURI uri = clientUri(factory.getClient());
			assertThat(uri).isNotNull();
			assertThat(uri.getHost()).isEqualTo("127.0.0.1");
			assertThat(uri.getPort()).isEqualTo(6379);
			assertThat(uri.getDatabase()).isEqualTo(2);
		}
	}

	@Test
	void masterReplicaClientIsBoundToADataUriSoPubSubHasATarget() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("orders", RedisMode.MASTER_REPLICA)
			.nodes(Arrays.asList(RedisNodeAddress.of("10.0.0.1", 6379), RedisNodeAddress.of("10.0.0.2", 6379)))
			.build();
		try (LettuceConnectionFactory factory = factory(config)) {
			RedisURI uri = clientUri(factory.getClient());
			assertThat(uri).isNotNull();
			assertThat(uri.getHost()).isEqualTo("10.0.0.1");
		}
	}

	@Test
	void sentinelClientIsBoundToTheSentinelUri() {
		SentinelSettings sentinel = SentinelSettings.of("mymaster",
				Collections.singletonList(RedisNodeAddress.of("10.0.0.11", 26379)),
				Credentials.of("sentinel-user", "sentinel-pw".toCharArray()));
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("orders", RedisMode.SENTINEL)
			.sentinel(sentinel)
			.build();
		try (LettuceConnectionFactory factory = factory(config)) {
			RedisURI uri = clientUri(factory.getClient());
			assertThat(uri).isNotNull();
			assertThat(uri.getSentinelMasterId()).isEqualTo("mymaster");
		}
	}

	@Test
	void clusterClientKeepsAllSeedUris() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("cluster-cache", RedisMode.CLUSTER)
			.nodes(Arrays.asList(RedisNodeAddress.of("10.0.0.1", 6379), RedisNodeAddress.of("10.0.0.2", 6379)))
			.build();
		try (LettuceConnectionFactory factory = factory(config)) {
			Iterable<RedisURI> initialUris = readField(factory.getClient(), "initialUris");
			assertThat(initialUris).hasSize(2);
			ClusterClientOptions options = (ClusterClientOptions) factory.getClient().getOptions();
			assertThat(options.getTimeoutOptions().getSource().getTimeout(null))
				.isEqualTo(Duration.ofSeconds(3).toNanos());
			assertThat(options.isValidateClusterNodeMembership()).isFalse();
		}
	}

	@Test
	void connectTimeoutIsAppliedToSocketOptionsIndependentlyOfCommandTimeout() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("cache", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.connectTimeout(Duration.ofMillis(700))
			.commandTimeout(Duration.ofSeconds(5))
			.build();
		ClientOptions options = LettuceConnectionFactory.baseOptions(config);
		assertThat(options.getSocketOptions().getConnectTimeout()).isEqualTo(Duration.ofMillis(700));
		assertThat(options.getTimeoutOptions().getSource()).isInstanceOf(SyncCommandTimeoutSource.class);
	}

	@Test
	void clusterReadinessFailureClosesTheConnection() {
		List<String> invocations = new ArrayList<>();
		StatefulRedisClusterConnection<byte[], byte[]> connection = clusterConnectionProxy(invocations);

		assertThatThrownBy(() -> LettuceConnectionFactory.prepareClusterConnection(connection, ReadFrom.MASTER,
				Duration.ofSeconds(1), "orders"))
			.isInstanceOf(RedisConnectionException.class)
			.hasMessageContaining("no usable master");

		assertThat(invocations).containsExactly("setReadFrom", "getPartitions", "close");
	}

	@Test
	void standaloneTimeoutUpdateRebuildsOptionsWithoutReplacingTheClient() {
		try (LettuceConnectionFactory factory = factory(standalone())) {
			AbstractRedisClient client = factory.getClient();

			factory.updateCommandTimeout(Duration.ofSeconds(7));

			assertThat(factory.getClient()).isSameAs(client);
			assertThat(client.getOptions().getTimeoutOptions().getSource())
				.isInstanceOf(SyncCommandTimeoutSource.class);
			assertThat(client.getOptions().getTimeoutOptions().getSource().getTimeout(null))
				.isEqualTo(Duration.ofSeconds(7).toNanos());
		}
	}

	@Test
	void clusterTimeoutUpdatePreservesClusterOptionsWithoutReplacingTheClient() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("orders", RedisMode.CLUSTER)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.build();
		try (LettuceConnectionFactory factory = factory(config)) {
			AbstractRedisClient client = factory.getClient();
			ClusterClientOptions before = (ClusterClientOptions) client.getOptions();

			factory.updateCommandTimeout(Duration.ofSeconds(8));

			assertThat(factory.getClient()).isSameAs(client);
			ClusterClientOptions after = (ClusterClientOptions) client.getOptions();
			assertThat(after.getTimeoutOptions().getSource()).isInstanceOf(SyncCommandTimeoutSource.class);
			assertThat(after.getTimeoutOptions().getSource().getTimeout(null))
				.isEqualTo(Duration.ofSeconds(8).toNanos());
			assertThat(after.getTopologyRefreshOptions()).isEqualTo(before.getTopologyRefreshOptions());
			assertThat(after.getMaxRedirects()).isEqualTo(before.getMaxRedirects());
			assertThat(after.isValidateClusterNodeMembership()).isFalse();
		}
	}

	@Test
	void closeIsIdempotent() {
		LettuceConnectionFactory factory = factory(standalone());
		factory.close();
		factory.close();
	}

	@SuppressWarnings("unchecked")
	private static StatefulRedisClusterConnection<byte[], byte[]> clusterConnectionProxy(List<String> invocations) {
		return (StatefulRedisClusterConnection<byte[], byte[]>) Proxy.newProxyInstance(
				LettuceConnectionFactoryTests.class.getClassLoader(),
				new Class<?>[] { StatefulRedisClusterConnection.class }, (proxy, method, args) -> {
					invocations.add(method.getName());
					if (method.getName().equals("getPartitions")) {
						return new Partitions();
					}
					return null;
				});
	}

	private static EasyRedisInstanceConfig standalone() {
		return EasyRedisInstanceConfig.builder("cache", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.database(2)
			.build();
	}

	private static LettuceConnectionFactory factory(EasyRedisInstanceConfig config) {
		return new LettuceConnectionFactory(config, EasyRedisClientResources.owned(ClientResourcesSettings.defaults()));
	}

	/**
	 * Lettuce keeps the bound URI private; read it reflectively to pin the wiring.
	 */
	private static RedisURI clientUri(AbstractRedisClient client) {
		return readField(client, "redisURI");
	}

	@SuppressWarnings("unchecked")
	private static <T> T readField(Object target, String name) {
		try {
			Field field = target.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return (T) field.get(target);
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException("cannot read field '" + name + "'", ex);
		}
	}

}

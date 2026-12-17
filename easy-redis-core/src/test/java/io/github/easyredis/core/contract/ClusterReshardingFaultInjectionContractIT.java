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

package io.github.easyredis.core.contract;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.metrics.EasyRedisMeters;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.metrics.MicrometerEasyRedisMetrics;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.ContainerSocketAddressResolver;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisProbes;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.cluster.SlotHash;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real non-empty Cluster slot migration with observable ASK and MOVED states. */
@Tag("redis-contract")
class ClusterReshardingFaultInjectionContractIT {

	private static final String INSTANCE = "cluster-reshard-fault";

	@Test
	void sameClientReadsThroughAskAndMovedWhileANonEmptySlotMoves() throws Exception {
		RedisTestEnvironment environment = RedisTestEnvironment.start(RedisDeploymentMode.CLUSTER);
		ClientResources lettuceResources = DefaultClientResources.builder()
			.socketAddressResolver(new ContainerSocketAddressResolver(environment.getTopology().addressResolver()))
			.build();
		List<RedisNodeAddress> nodes = new ArrayList<>();
		for (RedisNode node : environment.getTopology().getNodes(RedisNodeRole.MASTER)) {
			nodes.add(RedisNodeAddress.of(node.getClientEndpoint().getHost(), node.getClientEndpoint().getPort()));
		}
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder(INSTANCE, RedisMode.CLUSTER)
			.nodes(nodes)
			.commandTimeout(Duration.ofSeconds(5))
			.keyPrefix("reshard:")
			.build();
		LettuceConnectionFactory factory = new LettuceConnectionFactory(config,
				EasyRedisClientResources.external(lettuceResources));
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		EasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(registry, INSTANCE, MetricsSettings.defaults());
		DefaultEasyRedisClient client = new DefaultEasyRedisClient(factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), CoreContractSerializer.INSTANCE,
				new WorkScopeManager(config.getName()), new BackpressureGuard(config.getCapacity(), config.getName()),
				RetrySettings.defaults(), new BigKeyWarningListener() {
				}, metrics, null);
		Duration timeout = environment.getConfig().getCommandTimeout();
		RedisNode source = environment.getTopology().getNode("master-0");
		RedisNode target = environment.getTopology().getNode("master-1");
		String logicalKey = keyInSlotZero(config.getKeyPrefix());
		String physicalKey = config.getKeyPrefix() + logicalKey;
		try {
			factory.validate();
			client.string().set(logicalKey, "migrated-value");
			assertThat(RedisProbes.clusterSlotOwner(source.getDirectEndpoint(), 0,
					environment.getConfig().getProbeTimeout()))
				.isEqualTo(source.getInternalEndpoint());
			double successesBefore = successfulCommands(registry);

			try (RawNode sourceRaw = RawNode.connect(source.getDirectEndpoint(), timeout);
					RawNode targetRaw = RawNode.connect(target.getDirectEndpoint(), timeout)) {
				String sourceId = sourceRaw.commands().clusterMyId();
				String targetId = targetRaw.commands().clusterMyId();
				targetRaw.commands().clusterSetSlotImporting(0, sourceId);
				sourceRaw.commands().clusterSetSlotMigrating(0, targetId);
				assertThat(sourceRaw.commands()
					.migrate(target.getInternalEndpoint().getHost(), target.getInternalEndpoint().getPort(),
							physicalKey, 0, 5000))
					.isEqualTo("OK");

				assertThatThrownBy(() -> sourceRaw.commands().get(physicalKey)).hasMessageContaining("ASK");
				assertThat(client.string().get(logicalKey, String.class)).isEqualTo("migrated-value");
				targetRaw.commands().asking();
				assertThat(targetRaw.commands().exists(physicalKey)).isEqualTo(1);

				for (RedisNode master : environment.getTopology().getNodes(RedisNodeRole.MASTER)) {
					try (RawNode raw = RawNode.connect(master.getDirectEndpoint(), timeout)) {
						raw.commands().clusterSetSlotNode(0, targetId);
					}
				}
				assertThatThrownBy(() -> sourceRaw.commands().get(physicalKey)).hasMessageContaining("MOVED");
				assertThat(client.string().get(logicalKey, String.class)).isEqualTo("migrated-value");
			}

			assertThat(RedisProbes.clusterSlotOwner(source.getDirectEndpoint(), 0,
					environment.getConfig().getProbeTimeout()))
				.isEqualTo(target.getInternalEndpoint());
			assertThat(successfulCommands(registry)).isGreaterThanOrEqualTo(successesBefore + 2);
		}
		finally {
			client.close();
			factory.close();
			lettuceResources.shutdown(0, 5, TimeUnit.SECONDS);
			environment.close();
		}
	}

	private static String keyInSlotZero(String prefix) {
		for (int i = 0; i < 100_000; i++) {
			String candidate = "key-" + i;
			if (SlotHash.getSlot((prefix + candidate).getBytes(StandardCharsets.UTF_8)) == 0) {
				return candidate;
			}
		}
		throw new IllegalStateException("Unable to find a test key in Cluster slot zero");
	}

	private static double successfulCommands(MeterRegistry registry) {
		double count = 0;
		for (io.micrometer.core.instrument.Timer timer : registry.find(EasyRedisMeters.COMMAND_DURATION).timers()) {
			if (INSTANCE.equals(timer.getId().getTag("instance"))
					&& "success".equals(timer.getId().getTag("outcome"))) {
				count += timer.count();
			}
		}
		return count;
	}

	private static final class RawNode implements AutoCloseable {

		private final RedisClient client;

		private final StatefulRedisConnection<String, String> connection;

		private RawNode(RedisClient client, StatefulRedisConnection<String, String> connection) {
			this.client = client;
			this.connection = connection;
		}

		static RawNode connect(RedisEndpoint endpoint, Duration timeout) {
			RedisClient client = RedisClient.create(endpoint.toRedisUri(timeout));
			client.setOptions(ClientOptions.builder()
				.autoReconnect(false)
				.timeoutOptions(TimeoutOptions.enabled(timeout))
				.build());
			return new RawNode(client, client.connect());
		}

		io.lettuce.core.api.sync.RedisCommands<String, String> commands() {
			return this.connection.sync();
		}

		@Override
		public void close() {
			this.connection.close();
			this.client.shutdown();
		}

	}

}

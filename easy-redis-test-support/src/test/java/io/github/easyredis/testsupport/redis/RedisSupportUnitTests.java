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

package io.github.easyredis.testsupport.redis;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

import io.github.easyredis.testsupport.redis.internal.BoundedExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.DockerClientFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedisSupportUnitTests {

	@Test
	void deploymentModesDescribeExactTopologies() {
		assertMode(RedisDeploymentMode.STANDALONE, 1, 0, 0);
		assertMode(RedisDeploymentMode.MASTER_REPLICA, 1, 1, 0);
		assertMode(RedisDeploymentMode.SENTINEL, 1, 2, 3);
		assertMode(RedisDeploymentMode.CLUSTER, 3, 3, 0);
	}

	@Test
	void configurationIsImmutableValidatedAndDockerIsRequired(@TempDir Path directory) {
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.CLUSTER)
			.startupTimeout(Duration.ofSeconds(2))
			.probeTimeout(Duration.ofMillis(100))
			.commandTimeout(Duration.ofSeconds(3))
			.shutdownTimeout(Duration.ofMillis(200))
			.diagnosticDirectory(directory)
			.toxiproxyEnabled(true)
			.build();
		assertThat(config.getMode()).isEqualTo(RedisDeploymentMode.CLUSTER);
		assertThat(config.getDiagnosticDirectory()).isEqualTo(directory);
		assertThat(config.isToxiproxyEnabled()).isTrue();
		assertThat(config.isDockerRequired()).isFalse();
		String previous = System.getProperty(RedisTestConfig.DOCKER_REQUIRED_PROPERTY);
		try {
			System.setProperty(RedisTestConfig.DOCKER_REQUIRED_PROPERTY, "true");
			assertThat(config.isDockerRequired()).isTrue();
		}
		finally {
			if (previous == null) {
				System.clearProperty(RedisTestConfig.DOCKER_REQUIRED_PROPERTY);
			}
			else {
				System.setProperty(RedisTestConfig.DOCKER_REQUIRED_PROPERTY, previous);
			}
		}
		assertThatIllegalArgumentException().isThrownBy(
				() -> RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).startupTimeout(Duration.ZERO).build());
		assertThatIllegalArgumentException()
			.isThrownBy(() -> RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).redisImage(" ").build());
	}

	@Test
	void topologyResolvesOnlyKnownAnnounceAddresses() {
		RedisNode master = node("master-0", RedisNodeRole.MASTER, 16379, 26379);
		RedisNode replica = node("replica-0", RedisNodeRole.REPLICA, 16380, 26380);
		RedisTopology topology = RedisTopology.of(RedisDeploymentMode.MASTER_REPLICA, null,
				new ArrayList<>(Arrays.asList(master, replica)));
		assertThat(topology.getMaster()).isSameAs(master);
		assertThat(topology.getSeedEndpoint()).isEqualTo(master.getClientEndpoint());
		assertThat(topology.addressResolver().resolve(master.getInternalEndpoint()))
			.isEqualTo(master.getClientEndpoint());
		assertThat(topology.addressResolver().resolveDirect(replica.getInternalEndpoint()))
			.isEqualTo(replica.getDirectEndpoint());
		assertThatThrownBy(() -> topology.getNodes().add(master)).isInstanceOf(UnsupportedOperationException.class);
		assertThatIllegalArgumentException().isThrownBy(() -> topology.addressResolver().resolve("unknown", 6379))
			.withMessageContaining("refusing");
	}

	@Test
	void topologyResolvesVerifiedContainerIpAddresses() {
		RedisNode node = node("master-0", RedisNodeRole.MASTER, 16379, 26379);
		RedisNode withContainerIp = new RedisNode(node.getId(), node.getRole(), node.getInternalEndpoint(),
				node.getDirectEndpoint(), node.getClientEndpoint(),
				Collections.singletonList(new RedisEndpoint("172.18.0.2", 6379)));
		RedisTopology topology = RedisTopology.of(RedisDeploymentMode.STANDALONE, null,
				Collections.singletonList(withContainerIp));
		assertThat(topology.addressResolver().resolve("172.18.0.2", 6379)).isEqualTo(node.getClientEndpoint());
		assertThat(withContainerIp.getAnnouncedEndpoints()).containsExactly(node.getInternalEndpoint(),
				new RedisEndpoint("172.18.0.2", 6379));
	}

	@Test
	void diagnosticSnapshotRetainsFailuresLogsAndAddressMappings(@TempDir Path directory) throws Exception {
		RedisNode node = node("master-0", RedisNodeRole.MASTER, 16379, 26379);
		RedisProbeResult failed = new RedisProbeResult(node.getClientEndpoint(), false, null, "probe failed", 1234,
				Collections.<RedisEndpoint>emptyList(), Collections.<String, String>emptyMap());
		RedisDiagnosticSnapshot snapshot = RedisDiagnosticSnapshot.of(Instant.parse("2026-01-01T00:00:00Z"),
				RedisDeploymentMode.STANDALONE, true, node.toString(), Collections.singletonList(failed),
				Collections.singletonMap("master-0", "Redis log line"), Collections.singletonList("capture warning"));
		Path report = snapshot.writeTo(directory.resolve("nested/report.txt"));
		String text = new String(Files.readAllBytes(report), java.nio.charset.StandardCharsets.UTF_8);
		assertThat(text).contains("Redis log line", "probe failed", "capture warning", "internal=redis-master-0:6379",
				"direct=localhost:16379", "client=localhost:26379");
		assertThatThrownBy(() -> snapshot.getErrors().add("mutation"))
			.isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void faultsFailClearlyWhenProxyIsDisabled() {
		RedisTopology topology = RedisTopology.of(RedisDeploymentMode.STANDALONE, null,
				Collections.singletonList(node("master-0", RedisNodeRole.MASTER, 16379, 16379)));
		RedisFaultController faults = new RedisFaultController(
				RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build(), topology, Collections.emptyMap(),
				Collections.emptyMap());
		assertThat(faults.getProxiedNodeIds()).isEmpty();
		assertThatIllegalStateException().isThrownBy(() -> faults.disconnect("master-0"))
			.withMessageContaining("Toxiproxy is disabled");
		assertThatIllegalArgumentException().isThrownBy(() -> faults.addLatency("master-0", Duration.ZERO));
	}

	@Test
	void nonClusterReshardIsRejectedBeforeAnyNetworkOperation() {
		RedisTopology topology = RedisTopology.of(RedisDeploymentMode.STANDALONE, null,
				Collections.singletonList(node("master-0", RedisNodeRole.MASTER, 16379, 16379)));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> RedisProbes.reshardEmptySlot(topology, 0, topology.getMaster(), topology.getMaster(),
					Duration.ofMillis(10)))
			.withMessageContaining("CLUSTER");
	}

	@Test
	void clusterNodesParsingKeepsRealEndpointsAndSkipsHandshakes() {
		String nodes = "id1 redis-master-0:6379@16379 myself,master - 0 16383\r\n"
				+ "id2 redis-master-1:6379@16379 master - - 16384 32767\n"
				+ "id3 172.18.0.2:6379@16379,redis-master-2 master - - 32768 49151\n"
				+ "bad :6379@16379 handshake - - 0 0\r\n";
		assertThat(RedisProbes.parseClusterNodes(nodes)).containsExactly(new RedisEndpoint("redis-master-0", 6379),
				new RedisEndpoint("redis-master-1", 6379), new RedisEndpoint("redis-master-2", 6379));
	}

	@Test
	void reshardFailureStabilizesEveryMasterAndPropagatesTheOriginalError() {
		RedisNode source = node("master-0", RedisNodeRole.MASTER, 16379, 26379);
		RedisNode target = node("master-1", RedisNodeRole.MASTER, 16380, 26380);
		RedisNode replica = node("replica-0", RedisNodeRole.REPLICA, 16381, 26381);
		RedisTopology topology = RedisTopology.of(RedisDeploymentMode.CLUSTER, null,
				new ArrayList<>(Arrays.asList(source, target, replica)));
		final List<String> calls = new ArrayList<>();
		RedisProbes.ReshardControl control = new RedisProbes.ReshardControl() {
			@Override
			public long keyCount(RedisNode node, int slot) {
				calls.add("count");
				return 0;
			}

			@Override
			public String nodeId(RedisNode node) {
				return "id-" + node.getId();
			}

			@Override
			public void importing(RedisNode node, int slot, String sourceId) {
				calls.add("importing");
			}

			@Override
			public void migrating(RedisNode node, int slot, String targetId) {
				calls.add("migrating");
				throw new IllegalStateException("boom");
			}

			@Override
			public void stable(RedisNode node, int slot) {
				calls.add("stable-" + node.getId());
			}

			@Override
			public void owner(RedisNode node, int slot, String ownerId) {
				calls.add("owner-" + node.getId() + "->" + ownerId);
			}
		};
		assertThatIllegalStateException()
			.isThrownBy(() -> RedisProbes.reshardEmptySlot(topology, 0, source, target, control))
			.withMessageContaining("boom");
		assertThat(calls)
			.contains("stable-master-0", "stable-master-1", "owner-master-0->id-master-0",
					"owner-master-1->id-master-0")
			.doesNotContain("stable-replica-0", "owner-replica-0->id-master-0");
	}

	@Test
	void failedReshardRollbackReportsEveryRecoveryFailure() {
		RedisNode source = node("master-0", RedisNodeRole.MASTER, 16379, 26379);
		RedisNode target = node("master-1", RedisNodeRole.MASTER, 16380, 26380);
		RedisTopology topology = RedisTopology.of(RedisDeploymentMode.CLUSTER, null,
				new ArrayList<>(Arrays.asList(source, target)));
		RedisProbes.ReshardControl control = new RedisProbes.ReshardControl() {
			@Override
			public long keyCount(RedisNode node, int slot) {
				return 0;
			}

			@Override
			public String nodeId(RedisNode node) {
				return "id-" + node.getId();
			}

			@Override
			public void importing(RedisNode node, int slot, String sourceId) {
				throw new IllegalStateException("primary failure");
			}

			@Override
			public void migrating(RedisNode node, int slot, String targetId) {
			}

			@Override
			public void stable(RedisNode node, int slot) {
				throw new IllegalStateException("stable failed " + node.getId());
			}

			@Override
			public void owner(RedisNode node, int slot, String ownerId) {
				throw new IllegalStateException("owner failed " + node.getId());
			}
		};
		assertThatIllegalStateException()
			.isThrownBy(() -> RedisProbes.reshardEmptySlot(topology, 0, source, target, control))
			.withMessageContaining("discard this Redis test environment")
			.satisfies(ex -> assertThat(ex.getSuppressed()).hasSize(4));
	}

	@Test
	@EnabledIf("dockerUnavailable")
	void unavailableDockerIsARealStartupFailureWithDiagnostics(@TempDir Path directory) throws Exception {
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.STANDALONE)
			.startupTimeout(Duration.ofSeconds(2))
			.commandTimeout(Duration.ofSeconds(2))
			.probeTimeout(Duration.ofMillis(100))
			.shutdownTimeout(Duration.ofMillis(200))
			.diagnosticDirectory(directory)
			.build();
		assertThatIllegalStateException().isThrownBy(() -> RedisTestEnvironment.start(config))
			.withMessageContaining("Docker is required");
		try (Stream<Path> reports = Files.list(directory)) {
			assertThat(reports.count()).isEqualTo(1);
		}
	}

	static boolean dockerUnavailable() {
		return !BoundedExecutor.call("unit-test Docker availability", Duration.ofSeconds(30), new Callable<Boolean>() {
			@Override
			public Boolean call() {
				return DockerClientFactory.instance().isDockerAvailable();
			}
		});
	}

	private static void assertMode(RedisDeploymentMode mode, int masters, int replicas, int sentinels) {
		assertThat(mode.getMasterCount()).isEqualTo(masters);
		assertThat(mode.getReplicaCount()).isEqualTo(replicas);
		assertThat(mode.getSentinelCount()).isEqualTo(sentinels);
		assertThat(mode.getNodeCount()).isEqualTo(masters + replicas + sentinels);
	}

	private static RedisNode node(String id, RedisNodeRole role, int directPort, int proxyPort) {
		return new RedisNode(id, role, new RedisEndpoint("redis-" + id, 6379),
				new RedisEndpoint("localhost", directPort), new RedisEndpoint("localhost", proxyPort));
	}

}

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

import java.util.List;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Docker-only three-master/three-replica Cluster contract. */
public class ClusterRedisContractIT extends RedisContract {

	@Override
	protected RedisDeploymentMode deploymentMode() {
		return RedisDeploymentMode.CLUSTER;
	}

	@Test
	@Order(3)
	void announcedClusterAddressesResolveAndEveryPeerIsProbed() {
		RedisTopology topology = environment().getTopology();
		for (RedisNode seed : topology.getNodes()) {
			String info = RedisProbes.clusterInfo(seed.getClientEndpoint(),
					environment().getConfig().getProbeTimeout());
			assertThat(info).contains("cluster_state:ok", "cluster_slots_assigned:16384");
			List<RedisEndpoint> announced = RedisProbes.clusterNodes(seed.getClientEndpoint(),
					environment().getConfig().getProbeTimeout());
			assertThat(announced).hasSize(6);
			for (RedisEndpoint address : announced) {
				RedisEndpoint mapped = topology.addressResolver().resolve(address);
				assertThat(RedisProbes.ping(mapped, environment().getConfig().getProbeTimeout()).isSuccessful())
					.as("announced %s resolved as %s", address, mapped)
					.isTrue();
			}
		}
	}

	@Test
	@Order(100)
	void emptyClusterSlotCanBeReshardedWithoutAnEasyRedisClient() {
		RedisTopology topology = environment().getTopology();
		RedisNode source = topology.getNode("master-0");
		RedisNode target = topology.getNode("master-1");
		RedisEndpoint sourceOwner = RedisProbes.clusterSlotOwner(source.getDirectEndpoint(), 0,
				environment().getConfig().getProbeTimeout());
		assertThat(sourceOwner).as("slot 0 owner before reshard").isEqualTo(source.getInternalEndpoint());
		RedisProbes.reshardEmptySlot(topology, 0, source, target, environment().getConfig().getCommandTimeout());
		RedisEndpoint newOwner = RedisProbes.clusterSlotOwner(source.getDirectEndpoint(), 0,
				environment().getConfig().getProbeTimeout());
		assertThat(newOwner).as("slot 0 owner after reshard").isEqualTo(target.getInternalEndpoint());
		assertThat(RedisProbes.clusterInfo(source.getClientEndpoint(), environment().getConfig().getProbeTimeout()))
			.contains("cluster_state:ok");
	}

}

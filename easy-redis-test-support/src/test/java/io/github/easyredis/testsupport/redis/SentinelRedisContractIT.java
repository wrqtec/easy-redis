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

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import io.github.easyredis.testsupport.redis.internal.BoundedExecutor;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Docker-only one-master/two-replica/three-Sentinel contract. */
public class SentinelRedisContractIT extends RedisContract {

	@Override
	protected RedisDeploymentMode deploymentMode() {
		return RedisDeploymentMode.SENTINEL;
	}

	@Test
	@Order(3)
	void announcedSentinelAddressesResolveAndAreReachable() {
		RedisTopology topology = environment().getTopology();
		for (RedisNode sentinel : topology.getNodes(RedisNodeRole.SENTINEL)) {
			InetSocketAddress announcedMaster = RedisProbes.sentinelMaster(sentinel.getClientEndpoint(),
					topology.getMasterName(), environment().getConfig().getProbeTimeout());
			RedisEndpoint master = topology.addressResolver()
				.resolve(new RedisEndpoint(announcedMaster.getHostString(), announcedMaster.getPort()));
			assertThat(master).isEqualTo(topology.getNode("master-0").getClientEndpoint());
			assertThat(RedisProbes.ping(master, environment().getConfig().getProbeTimeout()).isSuccessful()).isTrue();
			List<RedisEndpoint> replicas = RedisProbes.sentinelReplicas(sentinel.getClientEndpoint(),
					topology.getMasterName(), environment().getConfig().getProbeTimeout());
			assertThat(replicas).hasSize(2);
			for (RedisEndpoint announced : replicas) {
				RedisEndpoint mapped = topology.addressResolver().resolve(announced);
				assertThat(RedisProbes.ping(mapped, environment().getConfig().getProbeTimeout()).isSuccessful())
					.isTrue();
			}
		}
	}

	@Test
	@Order(200)
	void killingMasterLeadsToAResolvablePromotedMaster() {
		RedisTopology topology = environment().getTopology();
		RedisNode sentinel = topology.getNodes(RedisNodeRole.SENTINEL).get(0);
		InetSocketAddress originalAddress = RedisProbes.sentinelMaster(sentinel.getClientEndpoint(),
				topology.getMasterName(), environment().getConfig().getProbeTimeout());
		RedisEndpoint original = new RedisEndpoint(originalAddress.getHostString(), originalAddress.getPort());
		AtomicReference<RedisEndpoint> promoted = new AtomicReference<>();
		environment().faults().killMaster();
		BoundedExecutor.await("Sentinel failover", environment().getConfig().getStartupTimeout(),
				Duration.ofMillis(250), new Callable<Boolean>() {
					@Override
					public Boolean call() {
						InetSocketAddress address = RedisProbes.sentinelMaster(sentinel.getClientEndpoint(),
								topology.getMasterName(), environment().getConfig().getProbeTimeout());
						RedisEndpoint announced = new RedisEndpoint(address.getHostString(), address.getPort());
						if (original.equals(announced)) {
							return false;
						}
						RedisEndpoint mapped = topology.addressResolver().resolve(announced);
						if (RedisProbes.ping(mapped, environment().getConfig().getProbeTimeout()).isSuccessful()) {
							promoted.set(mapped);
							return true;
						}
						return false;
					}
				});
		assertThat(promoted.get()).isNotNull().isNotEqualTo(topology.getMaster().getClientEndpoint());
	}

}

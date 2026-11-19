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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reusable M0 test contract for every {@link RedisDeploymentMode}. It deliberately uses
 * raw Lettuce commands only: PING, topology discovery, address resolution,
 * Sentinel/Cluster readiness and an empty-slot reshard. It does not create or define the
 * future Easy Redis client API.
 *
 * @author Easy Redis contributors
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public abstract class RedisContract {

	private RedisTestEnvironment environment;

	/**
	 * Select the real deployment under test.
	 * @return mode supplied to the environment
	 */
	protected abstract RedisDeploymentMode deploymentMode();

	/**
	 * Whether client traffic should traverse Toxiproxy.
	 * @return {@code false} by default for the base four-mode TCK
	 */
	protected boolean toxiproxyEnabled() {
		return false;
	}

	@BeforeAll
	void startEnvironment() {
		this.environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(deploymentMode()).toxiproxyEnabled(toxiproxyEnabled()).build());
	}

	@AfterAll
	void closeEnvironment() {
		if (this.environment != null) {
			this.environment.close();
		}
	}

	/**
	 * Access the shared environment from additional mode-specific tests.
	 * @return running real Redis environment
	 */
	protected final RedisTestEnvironment environment() {
		return this.environment;
	}

	@Test
	@Order(1)
	void topologyHasExactlyTheRequestedShape() {
		RedisDeploymentMode mode = deploymentMode();
		RedisTopology topology = this.environment.getTopology();
		assertThat(topology.getMode()).isEqualTo(mode);
		assertThat(topology.getNodes(RedisNodeRole.MASTER)).hasSize(mode.getMasterCount());
		assertThat(topology.getNodes(RedisNodeRole.REPLICA)).hasSize(mode.getReplicaCount());
		assertThat(topology.getNodes(RedisNodeRole.SENTINEL)).hasSize(mode.getSentinelCount());
		assertThat(topology.getNodes()).hasSize(mode.getNodeCount());
	}

	@Test
	@Order(2)
	void everyMappedNodeAnswersRawPing() {
		for (RedisNode node : this.environment.getTopology().getNodes()) {
			RedisProbeResult result = RedisProbes.ping(node.getClientEndpoint(),
					this.environment.getConfig().getProbeTimeout());
			assertThat(result.isSuccessful()).as("%s via %s", node.getId(), node.getClientEndpoint()).isTrue();
			assertThat(result.getResponse()).isEqualTo("PONG");
			assertThat(result.getElapsedNanos()).isPositive();
		}
	}

}

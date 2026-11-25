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

import java.util.List;

import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Binds the core client contract against a master-replica pair. Adds the mode-specific
 * topology assertion (a replica is discovered through the connection factory's
 * MasterReplica routing).
 *
 * @author Easy Redis contributors
 */
@Tag("redis-contract")
class MasterReplicaCoreClientContractIT extends CoreClientContract {

	@Override
	protected RedisDeploymentMode deploymentMode() {
		return RedisDeploymentMode.MASTER_REPLICA;
	}

	@Test
	@Order(100)
	void topologyAnnouncesReplica() {
		List<io.github.easyredis.testsupport.redis.RedisNode> replicas = environment().getTopology()
			.getNodes(RedisNodeRole.REPLICA);
		assertThat(replicas).hasSize(1);
	}

}

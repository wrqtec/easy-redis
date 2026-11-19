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

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Docker-only end-to-end proxy, toxic and diagnostics contract. */
public class ToxiproxyRedisContractIT extends RedisContract {

	@Override
	protected RedisDeploymentMode deploymentMode() {
		return RedisDeploymentMode.STANDALONE;
	}

	@Override
	protected boolean toxiproxyEnabled() {
		return true;
	}

	@Test
	void proxyDisconnectAndLatencyAffectActualTraffic() {
		RedisNode node = environment().getTopology().getNode("master-0");
		environment().faults().addLatency(node.getId(), Duration.ofMillis(25));
		assertThat(RedisProbes.ping(node.getClientEndpoint(), environment().getConfig().getProbeTimeout())
			.getElapsedNanos()).isGreaterThanOrEqualTo(20_000_000L);
		environment().faults().clearLatency(node.getId());
		environment().faults().partition(node.getId());
		assertThat(
				RedisProbes.ping(node.getClientEndpoint(), environment().getConfig().getProbeTimeout()).isSuccessful())
			.isFalse();
		environment().faults().reconnect(node.getId());
		assertThat(
				RedisProbes.ping(node.getClientEndpoint(), environment().getConfig().getProbeTimeout()).isSuccessful())
			.isTrue();
		assertThatCode(() -> environment().captureDiagnostics()).doesNotThrowAnyException();
	}

}

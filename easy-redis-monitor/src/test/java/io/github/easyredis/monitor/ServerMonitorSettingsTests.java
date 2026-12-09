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
package io.github.easyredis.monitor;

import java.time.Duration;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServerMonitorSettingsTests {

	@Test
	void monitorDoesNotFallBackToBusinessOrAnonymousCredentials() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("orders", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("localhost", 6379)))
			.build();
		assertThatThrownBy(() -> ServerMonitor.create("orders", config, settings()))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("monitor-only ACL");
	}

	@Test
	void sentinelDoesNotFallBackToDataCredentials() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("orders", RedisMode.SENTINEL)
			.credentials(Credentials.of("monitor", "secret".toCharArray()))
			.sentinel(SentinelSettings.of("mymaster",
					Collections.singletonList(RedisNodeAddress.of("localhost", 26379)), Credentials.NONE))
			.build();
		assertThatThrownBy(() -> ServerMonitor.create("orders", config, settings()))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("sentinel monitor credentials");
	}

	@Test
	void groupRegistersIndependentInstancesBeforeStartingTheSharedBudget() {
		ServerMonitorGroup group = ServerMonitorGroup.create(settings());
		try {
			group.register("orders", monitorConfig());
			assertThat(group.snapshot("orders").getStatus()).isEqualTo(ServerMonitorSnapshot.Status.EMPTY);
			assertThat(group.snapshot("missing")).isNull();
			assertThatThrownBy(() -> group.register("orders", monitorConfig()))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("duplicate monitor instance");
		}
		finally {
			group.close();
		}
	}

	private static EasyRedisInstanceConfig monitorConfig() {
		return EasyRedisInstanceConfig.builder("orders", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("localhost", 6379)))
			.credentials(Credentials.of("monitor", "secret".toCharArray()))
			.build();
	}

	private static MonitorCollectionSettings settings() {
		return MonitorCollectionSettings.builder().timeout(Duration.ofMillis(100)).build();
	}

}

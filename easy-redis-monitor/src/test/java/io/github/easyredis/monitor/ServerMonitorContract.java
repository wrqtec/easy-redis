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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.StatusOutput;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.CommandType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class ServerMonitorContract {

	private static final String USER = "easy-monitor";

	private static final String PASSWORD = "monitor-secret-123";

	private static final String DENIED_USER = "easy-monitor-denied";

	private RedisTestEnvironment environment;

	protected abstract RedisDeploymentMode deploymentMode();

	@BeforeAll
	void startRedis() {
		this.environment = RedisTestEnvironment.start(RedisTestConfig.builder(deploymentMode()).build());
		for (RedisNode node : this.environment.getTopology().getNodes()) {
			if (node.getRole() == RedisNodeRole.SENTINEL) {
				admin(node.getClientEndpoint(), USER, "resetkeys", "resetchannels", "-@all", "+ping", "+info",
						"+sentinel|masters", "+sentinel|master", "+sentinel|replicas", "+sentinel|sentinels");
			}
			else {
				admin(node.getClientEndpoint(), USER, "resetkeys", "resetchannels", "-@all", "+ping", "+info",
						"+cluster|info", "+cluster|nodes");
			}
			admin(node.getClientEndpoint(), DENIED_USER, "resetkeys", "resetchannels", "-@all", "+ping");
		}
	}

	@AfterAll
	void closeRedis() {
		if (this.environment != null) {
			this.environment.close();
		}
	}

	@Test
	void monitorAclCollectsAllowlistedDataAndRejectsBusinessAndAdministrativeCommands() {
		Set<Long> baseline = redisThreads();
		ServerMonitorGroup monitor = ServerMonitorGroup.create(settings(true));
		monitor.register("monitor", config(USER), addressResolver());
		monitor.start();
		try {
			ServerMonitorSnapshot snapshot = monitor.snapshot("monitor");
			assertThat(snapshot.getStatus()).isEqualTo(ServerMonitorSnapshot.Status.UP);
			assertThat(snapshot.getServer().getInfoByNode()).isNotEmpty();
			for (ServerInfo info : snapshot.getServer().getInfoByNode().values()) {
				assertThat(info.getNumbers()).containsKey("used_memory");
			}
			assertTopology(snapshot.getServer());
			RedisNode master = this.environment.getTopology().getNodes(RedisNodeRole.MASTER).get(0);
			RedisClient businessClient = RedisClient.create(uri(master.getClientEndpoint(), USER, PASSWORD));
			try (StatefulRedisConnection<String, String> connection = businessClient.connect()) {
				assertThatThrownBy(() -> connection.sync().set("business-key", "forbidden"))
					.hasMessageContaining("NOPERM");
				assertThatThrownBy(() -> connection.sync().get("business-key")).hasMessageContaining("NOPERM");
			}
			finally {
				businessClient.shutdown();
			}
			if (deploymentMode() == RedisDeploymentMode.SENTINEL) {
				RedisNode sentinel = this.environment.getTopology().getNodes(RedisNodeRole.SENTINEL).get(0);
				RedisClient sentinelClient = RedisClient.create(uri(sentinel.getClientEndpoint(), USER, PASSWORD));
				try (StatefulRedisConnection<String, String> connection = sentinelClient.connect()) {
					assertThatThrownBy(() -> connection.sync()
						.dispatch(CommandType.SENTINEL, new StatusOutput<>(StringCodec.UTF8),
								new CommandArgs<>(StringCodec.UTF8).add("RESET").add("*")))
						.hasMessageContaining("NOPERM");
				}
				finally {
					sentinelClient.shutdown();
				}
			}
		}
		finally {
			monitor.close();
		}
		awaitNoNewThreads(baseline);
	}

	@Test
	void criticalMonitorFailsClosedWithoutInfoPermission() {
		Set<Long> baseline = redisThreads();
		assertThatThrownBy(() -> ServerMonitor.create("denied", config(DENIED_USER), settings(true), addressResolver()))
			.hasMessageContaining("critical monitor collection failed");
		awaitNoNewThreads(baseline);
	}

	@Test
	void nonCriticalInvalidCredentialsRemainStaleAndReleaseResourcesOnClose() {
		Set<Long> baseline = redisThreads();
		ServerMonitor monitor = ServerMonitor.create("denied", config(DENIED_USER), settings(false), addressResolver());
		try {
			long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
			while (monitor.snapshot().getStatus() != ServerMonitorSnapshot.Status.STALE
					&& System.nanoTime() < deadline) {
				Thread.sleep(20);
			}
			assertThat(monitor.snapshot().getStatus()).isEqualTo(ServerMonitorSnapshot.Status.STALE);
			assertThat(monitor.snapshot().getServer()).isNull();
			assertThat(monitor.snapshot().getErrorType()).contains("RedisCommandExecutionException");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
		finally {
			monitor.close();
		}
		awaitNoNewThreads(baseline);
	}

	protected void assertTopology(ServerSnapshot snapshot) {
	}

	private MonitorCollectionSettings settings(boolean critical) {
		return MonitorCollectionSettings.builder()
			.interval(Duration.ofMillis(100))
			.timeout(Duration.ofSeconds(2))
			.maxConcurrent(2)
			.critical(critical)
			.build();
	}

	private EasyRedisInstanceConfig config(String username) {
		Credentials credentials = Credentials.of(username, PASSWORD.toCharArray());
		RedisMode mode = RedisMode.valueOf(deploymentMode().name());
		List<RedisNodeAddress> dataNodes = new ArrayList<>();
		for (RedisNode node : this.environment.getTopology().getNodes()) {
			if (node.getRole() != RedisNodeRole.SENTINEL) {
				dataNodes.add(address(node.getClientEndpoint()));
			}
		}
		EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder("monitor", mode)
			.nodes(dataNodes)
			.credentials(credentials)
			.connectTimeout(Duration.ofSeconds(1))
			.commandTimeout(Duration.ofSeconds(1));
		if (mode == RedisMode.SENTINEL) {
			List<RedisNodeAddress> sentinels = new ArrayList<>();
			for (RedisNode node : this.environment.getTopology().getNodes(RedisNodeRole.SENTINEL)) {
				sentinels.add(address(node.getClientEndpoint()));
			}
			builder
				.sentinel(SentinelSettings.of(this.environment.getTopology().getMasterName(), sentinels, credentials));
		}
		return builder.build();
	}

	private MonitorAddressResolver addressResolver() {
		Map<String, RedisNodeAddress> resolved = new HashMap<>();
		for (RedisNode node : this.environment.getTopology().getNodes()) {
			for (RedisEndpoint announced : node.getAnnouncedEndpoints()) {
				resolved.put(announced.getHost() + ":" + announced.getPort(), address(node.getClientEndpoint()));
			}
		}
		return (host, port) -> resolved.getOrDefault(host + ":" + port, RedisNodeAddress.of(host, port));
	}

	private static void admin(RedisEndpoint endpoint, String username, String... rules) {
		RedisClient client = RedisClient.create(RedisURI.create(endpoint.getHost(), endpoint.getPort()));
		try (StatefulRedisConnection<String, String> connection = client.connect()) {
			CommandArgs<String, String> args = new CommandArgs<>(StringCodec.UTF8).add("SETUSER")
				.add(username)
				.add("on")
				.add(">" + PASSWORD);
			for (String rule : rules) {
				args.add(rule);
			}
			String result = connection.sync().dispatch(CommandType.ACL, new StatusOutput<>(StringCodec.UTF8), args);
			assertThat(result).isEqualTo("OK");
		}
		finally {
			client.shutdown();
		}
	}

	private static RedisURI uri(RedisEndpoint endpoint, String username, String password) {
		return RedisURI.builder()
			.withHost(endpoint.getHost())
			.withPort(endpoint.getPort())
			.withAuthentication(username, password)
			.withTimeout(Duration.ofSeconds(2))
			.build();
	}

	private static RedisNodeAddress address(RedisEndpoint endpoint) {
		return RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort());
	}

	private static Set<Long> redisThreads() {
		Set<Long> ids = new HashSet<>();
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			if (thread.isAlive()
					&& (thread.getName().startsWith("lettuce-") || thread.getName().startsWith("easyredis-monitor-"))) {
				ids.add(thread.getId());
			}
		}
		return ids;
	}

	private static void awaitNoNewThreads(Set<Long> baseline) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (System.nanoTime() < deadline) {
			Set<Long> remaining = redisThreads();
			remaining.removeAll(baseline);
			if (remaining.isEmpty()) {
				return;
			}
			try {
				Thread.sleep(50);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
		Set<Long> remaining = redisThreads();
		remaining.removeAll(baseline);
		assertThat(remaining).isEmpty();
	}

}

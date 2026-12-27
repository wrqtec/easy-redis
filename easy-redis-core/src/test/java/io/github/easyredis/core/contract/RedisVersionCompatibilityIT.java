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
import java.util.Collections;
import java.util.function.Consumer;

import io.lettuce.core.AclSetuserArgs;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.protocol.CommandType;
import io.lettuce.core.resource.DefaultClientResources;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisTestConfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-server compatibility checks for the Redis image selected by docker-verify. Redis 5
 * verifies legacy password authentication and explicitly reports ACL as unsupported;
 * Redis 6+ additionally verifies an ACL user through the actual core connection factory.
 *
 * @author Easy Redis contributors
 */
@Tag("redis-contract")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RedisVersionCompatibilityIT {

	private static final String ADMIN_PASSWORD = "compat-admin";

	private static final String ACL_USER = "compat-user";

	private static final String ACL_PASSWORD = "compat-secret";

	private GenericContainer<?> redis;

	private RedisClient adminClient;

	private StatefulRedisConnection<String, String> adminConnection;

	private int major;

	private String serverVersion;

	@BeforeAll
	void startRedis() {
		String image = RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build().getRedisImage();
		this.major = requestedMajor(image);
		this.redis = new GenericContainer<>(DockerImageName.parse(image)).withExposedPorts(6379)
			.withCommand("redis-server", "--save", "", "--appendonly", "no", "--requirepass", ADMIN_PASSWORD)
			.waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1))
			.withStartupTimeout(Duration.ofSeconds(90));
		this.redis.start();
		RedisURI uri = RedisURI.builder()
			.withHost(this.redis.getHost())
			.withPort(this.redis.getMappedPort(6379))
			.withPassword(ADMIN_PASSWORD.toCharArray())
			.withTimeout(Duration.ofSeconds(5))
			.build();
		this.adminClient = RedisClient.create(uri);
		this.adminConnection = this.adminClient.connect();
		String info = this.adminConnection.sync().info("server");
		for (String line : info.split("\\R")) {
			if (line.startsWith("redis_version:")) {
				this.serverVersion = line.substring("redis_version:".length());
			}
		}
	}

	@AfterAll
	void stopRedis() {
		if (this.adminConnection != null) {
			this.adminConnection.close();
		}
		if (this.adminClient != null) {
			this.adminClient.shutdown();
		}
		if (this.redis != null) {
			this.redis.stop();
		}
	}

	@Test
	@Order(1)
	void requestedServerMajorAndLegacyPasswordAreVerified() {
		assertThat(this.serverVersion).as("INFO SERVER from %s", this.redis.getDockerImageName()).isNotNull();
		assertThat(Integer.parseInt(this.serverVersion.split("\\.")[0])).isEqualTo(this.major);
		assertThat(this.adminConnection.sync().ping()).isEqualTo("PONG");

		RedisClient anonymous = RedisClient.create(RedisURI.builder()
			.withHost(this.redis.getHost())
			.withPort(this.redis.getMappedPort(6379))
			.withTimeout(Duration.ofSeconds(5))
			.build());
		try {
			assertThatThrownBy(() -> anonymous.connect()).hasStackTraceContaining("NOAUTH");
		}
		finally {
			anonymous.shutdown();
		}
	}

	@Test
	@Order(2)
	void coreFactoryExecutesLuaWithLegacyPassword() {
		withCoreCommands(Credentials.of(null, ADMIN_PASSWORD.toCharArray()), (commands) -> {
			byte[] key = bytes("compat:lua");
			Object result = commands.eval("return redis.call('set', 'compat:lua', 'from-lua')",
					ScriptOutputType.STATUS);
			assertThat(result).isEqualTo("OK");
			assertThat(commands.get(key)).isEqualTo(bytes("from-lua"));
		});
	}

	@Test
	@Order(3)
	void aclIsEnforcedOnVersionsThatSupportIt() {
		if (this.major == 5) {
			assertThatThrownBy(() -> this.adminConnection.sync().aclWhoami()).hasMessageContaining("unknown command");
			return;
		}
		AclSetuserArgs rules = AclSetuserArgs.Builder.on()
			.addPassword(ACL_PASSWORD)
			.keyPattern("compat:*")
			.addCommand(CommandType.PING)
			.addCommand(CommandType.GET)
			.addCommand(CommandType.SET)
			.addCommand(CommandType.EVAL);
		this.adminConnection.sync().aclSetuser(ACL_USER, rules);
		withCoreCommands(Credentials.of(ACL_USER, ACL_PASSWORD.toCharArray()), (commands) -> {
			assertThat(commands.ping()).isEqualTo("PONG");
			byte[] allowed = bytes("compat:acl");
			commands.set(allowed, bytes("allowed"));
			assertThat(commands.get(allowed)).isEqualTo(bytes("allowed"));
			Object aclEval = commands.eval("return 1", ScriptOutputType.INTEGER);
			assertThat(aclEval).isEqualTo(1L);
			assertThatThrownBy(() -> commands.get(bytes("other:key"))).hasMessageContaining("NOPERM");
		});
	}

	private void withCoreCommands(Credentials credentials, Consumer<RedisCommands<byte[], byte[]>> check) {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("compat-" + this.major, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of(this.redis.getHost(), this.redis.getMappedPort(6379))))
			.credentials(credentials)
			.commandTimeout(Duration.ofSeconds(5))
			.build();
		io.lettuce.core.resource.ClientResources lettuceResources = DefaultClientResources.create();
		LettuceConnectionFactory factory = new LettuceConnectionFactory(config,
				EasyRedisClientResources.external(lettuceResources));
		try {
			factory.validate();
			check.accept(((StatefulRedisConnection<byte[], byte[]>) factory.getConnection()).sync());
		}
		finally {
			factory.close();
			lettuceResources.shutdown();
		}
	}

	private static int requestedMajor(String image) {
		String explicit = System.getProperty("easy.redis.tests.redis-major");
		if (explicit != null) {
			return Integer.parseInt(explicit);
		}
		int name = image.lastIndexOf("redis:");
		if (name < 0) {
			throw new IllegalArgumentException("Redis image tag is required: " + image);
		}
		String tag = image.substring(name + "redis:".length()).split("@")[0];
		return Integer.parseInt(tag.split("\\.")[0]);
	}

	private static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

}

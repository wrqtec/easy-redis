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
package io.github.easyredis.autoconfigure.boot4;

import java.time.Duration;
import java.util.UUID;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.lettuce.core.AclSetuserArgs;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.protocol.CommandType;
import org.junit.jupiter.api.Test;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real standalone Redis acceptance for rolling ACL password rotation with a same-build
 * restart.
 */
class EasyRedisRollingPasswordRotationIT {

	private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(5);

	@Test
	void rollingPasswordRotationSupportsSameBuildRestart() {
		String id = UUID.randomUUID().toString().replace("-", "");
		String username = "er514_" + id;
		String oldPassword = "old-" + id + "-password";
		String newPassword = "new-" + id + "-password";
		String key = "er514:rotation:" + id + ":value";
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).build();
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(config)) {
			RedisEndpoint endpoint = environment.getTopology().getSeedEndpoint();
			try (BoundedRedisClient adminClient = BoundedRedisClient.create(endpoint.toRedisUri(COMMAND_TIMEOUT));
					StatefulRedisConnection<String, String> adminConnection = adminClient.connect()) {
				RedisCommands<String, String> admin = adminConnection.sync();
				createUser(admin, username, oldPassword, key);
				try (AclCleanup ignored = new AclCleanup(admin, username, key);
						ConfigurableApplicationContext oldContext = application(endpoint, username, oldPassword)
							.run()) {
					EasyRedisClient oldClient = oldContext.getBean("easyRedisClient", EasyRedisClient.class);
					oldClient.string().set(key, "old-value");
					assertThat(oldClient.string().get(key, String.class)).isEqualTo("old-value");

					admin.aclSetuser(username, AclSetuserArgs.Builder.addPassword(newPassword));
					try (ConfigurableApplicationContext newContext = application(endpoint, username, newPassword)
						.run()) {
						EasyRedisClient newClient = newContext.getBean("easyRedisClient", EasyRedisClient.class);
						assertThat(newClient.string().get(key, String.class)).isEqualTo("old-value");
						newClient.string().set(key, "new-value");
						assertThat(oldClient.string().get(key, String.class)).isEqualTo("new-value");

						oldContext.close();
						admin.aclSetuser(username, AclSetuserArgs.Builder.removePassword(oldPassword));
						assertThat(newClient.string().get(key, String.class)).isEqualTo("new-value");
						assertOldCredentialsRejected(endpoint, username, oldPassword);
					}
				}
			}
		}
	}

	private static SpringApplicationBuilder application(RedisEndpoint endpoint, String username, String password) {
		return new SpringApplicationBuilder(TestApplication.class).web(WebApplicationType.NONE)
			.properties("spring.main.banner-mode=off", "easy.redis.mode=standalone", "easy.redis.nodes=" + endpoint,
					"easy.redis.username=" + username, "easy.redis.password=" + password,
					"easy.redis.command-timeout=" + COMMAND_TIMEOUT);
	}

	private static void createUser(RedisCommands<String, String> admin, String username, String password, String key) {
		AclSetuserArgs rules = AclSetuserArgs.Builder.on()
			.keyPattern(key)
			.addCommand(CommandType.GET)
			.addCommand(CommandType.SET)
			.addCommand(CommandType.PING)
			.addPassword(password);
		try {
			admin.aclSetuser(username, rules);
		}
		catch (RuntimeException ex) {
			throw new AssertionError("ER-514 requires standalone Redis 6+ and an ACL-capable default connection; "
					+ "could not create the test ACL user", ex);
		}
	}

	private static void assertOldCredentialsRejected(RedisEndpoint endpoint, String username, String oldPassword) {
		RedisURI oldCredentials = RedisURI.builder(endpoint.toRedisUri(COMMAND_TIMEOUT))
			.withAuthentication(username, oldPassword)
			.build();
		try (BoundedRedisClient oldClient = BoundedRedisClient.create(oldCredentials)) {
			assertThatThrownBy(() -> {
				try (StatefulRedisConnection<String, String> connection = oldClient.connect()) {
					connection.sync().ping();
				}
			}).isInstanceOf(RedisConnectionException.class)
				.rootCause()
				.isInstanceOf(RedisCommandExecutionException.class)
				.hasMessageContaining("WRONGPASS");
		}
	}

	@SpringBootConfiguration
	@EnableAutoConfiguration
	static class TestApplication {

	}

	private static final class BoundedRedisClient implements AutoCloseable {

		private final RedisClient delegate;

		private BoundedRedisClient(RedisClient delegate) {
			this.delegate = delegate;
		}

		static BoundedRedisClient create(RedisURI uri) {
			RedisClient client = RedisClient.create(uri);
			// RedisURI.commandTimeout is Lettuce 7's immutable command timeout.
			return new BoundedRedisClient(client);
		}

		StatefulRedisConnection<String, String> connect() {
			return this.delegate.connect();
		}

		@Override
		public void close() {
			this.delegate.shutdown(Duration.ZERO, COMMAND_TIMEOUT);
		}

	}

	private static final class AclCleanup implements AutoCloseable {

		private final RedisCommands<String, String> admin;

		private final String username;

		private final String key;

		private AclCleanup(RedisCommands<String, String> admin, String username, String key) {
			this.admin = admin;
			this.username = username;
			this.key = key;
		}

		@Override
		public void close() {
			RuntimeException failure = null;
			try {
				this.admin.del(this.key);
			}
			catch (RuntimeException ex) {
				failure = ex;
			}
			try {
				this.admin.aclDeluser(this.username);
			}
			catch (RuntimeException ex) {
				if (failure == null) {
					failure = ex;
				}
				else {
					failure.addSuppressed(ex);
				}
			}
			if (failure != null) {
				throw failure;
			}
		}

	}

}

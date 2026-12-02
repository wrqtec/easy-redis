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

import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.lettuce.core.resource.DefaultClientResources;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.ResultUnknownException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Fault-injection contract against a Toxiproxy-proxied standalone Redis. Verifies the
 * failure and safety acceptance scenarios that require a real network: a mid-command
 * disconnect surfaces the non-replayable {@link ResultUnknownException}
 * ({@value io.github.easyredis.core.exception.EasyRedisErrorCode#RESULT_UNKNOWN}) instead
 * of a blind retry, injected latency drives the command timeout path, and the client
 * automatically serves traffic again after the connection is restored (lettuce
 * auto-reconnect).
 * <p>
 * Requires Docker. When Docker is unavailable the fixture fails closed through
 * {@link RedisTestEnvironment} with an actionable message instead of skipping, assuming
 * or mocking.
 *
 * @author Easy Redis contributors
 */
@Tag("redis-contract")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StandaloneFaultInjectionContractIT {

	private RedisTestEnvironment environment;

	private io.lettuce.core.resource.ClientResources lettuceResources;

	private LettuceConnectionFactory factory;

	private DefaultEasyRedisClient client;

	private String masterId;

	@BeforeAll
	void startEnvironment() {
		this.environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).toxiproxyEnabled(true).build());
		RedisNode master = this.environment.getTopology().getMaster();
		this.masterId = master.getId();
		RedisEndpoint endpoint = master.getClientEndpoint();
		this.lettuceResources = DefaultClientResources.builder()
			.socketAddressResolver(new ContainerSocketAddressResolver(this.environment.getTopology().addressResolver()))
			.build();
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("fault-injection-tck", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort())))
			.keyPrefix("fault:")
			.channelPrefix("faultchan:")
			.commandTimeout(Duration.ofSeconds(2))
			.build();
		this.factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(this.lettuceResources));
		this.client = new DefaultEasyRedisClient(this.factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), CoreContractSerializer.INSTANCE,
				new WorkScopeManager(config.getName()), new BackpressureGuard(config.getCapacity(), config.getName()),
				RetrySettings.defaults(), new BigKeyWarningListener() {
				});
		this.factory.validate();
	}

	@AfterAll
	void stopEnvironment() {
		if (this.client != null) {
			this.client.close();
		}
		if (this.factory != null) {
			this.factory.close();
		}
		if (this.lettuceResources != null) {
			this.lettuceResources.shutdown();
		}
		if (this.environment != null) {
			this.environment.close();
		}
	}

	@Test
	void midCommandDisconnectSurfacesResultUnknownWithoutReplay() throws Exception {
		String key = "fault:disconnect";
		this.client.string().set(key, "before");
		// Hold the response at the proxy so the disconnect cannot win the race against
		// an already completed local future.
		this.environment.faults().addLatency(this.masterId, Duration.ofSeconds(5));
		CompletableFuture<Void> command = CompletableFuture.runAsync(() -> this.client.string().set(key, "during"));
		try {
			Thread.sleep(100);
			this.environment.faults().partition(this.masterId);
			assertThatThrownBy(() -> command.join()).hasCauseInstanceOf(ResultUnknownException.class)
				.hasStackTraceContaining(EasyRedisErrorCode.RESULT_UNKNOWN.code());
		}
		finally {
			this.environment.faults().reconnect(this.masterId);
			this.environment.faults().clearLatency(this.masterId);
		}
		awaitRecovered();
		// no blind retry: after the partition heals the client settles on a coherent
		// value
		assertThat(this.client.string().get(key, String.class)).isIn("before", "during");
	}

	@Test
	void injectedLatencyDrivesTheCommandTimeoutPath() {
		this.environment.faults().addLatency(this.masterId, Duration.ofSeconds(5));
		try {
			assertThatThrownBy(() -> this.client.string().get("fault:latency", String.class))
				.isInstanceOf(ResultUnknownException.class)
				.hasMessageContaining(EasyRedisErrorCode.RESULT_UNKNOWN.code());
		}
		finally {
			this.environment.faults().clearLatency(this.masterId);
		}
		awaitRecovered();
	}

	@Test
	void clientAutomaticallyServesTrafficAgainAfterReconnect() {
		this.environment.faults().partition(this.masterId);
		assertThatThrownBy(() -> this.client.string().get("fault:recovery", String.class))
			.isInstanceOf(ResultUnknownException.class);
		this.environment.faults().reconnect(this.masterId);
		awaitRecovered();
		this.client.string().set("fault:recovery", "back");
		assertThat(this.client.string().get("fault:recovery", String.class)).isEqualTo("back");
	}

	/**
	 * Poll a probe command until the re-established connection serves it again, bounded
	 * so a regression in auto-reconnect fails instead of hanging.
	 */
	private void awaitRecovered() {
		long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (true) {
			try {
				this.client.string().get("fault:probe", String.class);
				return;
			}
			catch (RuntimeException ex) {
				if (System.nanoTime() > deadlineNanos) {
					throw new AssertionError("client did not recover within 30s of proxy reconnect", ex);
				}
				try {
					Thread.sleep(200L);
				}
				catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw new AssertionError("interrupted while awaiting recovery", interrupted);
				}
			}
		}
	}

}

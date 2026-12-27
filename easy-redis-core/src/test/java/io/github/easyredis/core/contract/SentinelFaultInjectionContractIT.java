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

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.metrics.EasyRedisMeters;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.metrics.MicrometerEasyRedisMetrics;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.ContainerSocketAddressResolver;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisProbes;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SentinelFaultInjectionContractIT {

	private static RedisTestEnvironment environment;

	private static ClientResources lettuceResources;

	private static LettuceConnectionFactory factory;

	@Test
	void sameClientSurvivesRealSentinelFailoverWithoutRefresh() throws Exception {
		environment = RedisTestEnvironment
			.start(RedisTestConfig.builder(RedisDeploymentMode.SENTINEL).toxiproxyEnabled(true).build());
		RedisEndpoint oldMaster = environment.getTopology().getMaster().getClientEndpoint();
		String oldMasterId = environment.getTopology().getMaster().getId();
		List<RedisNodeAddress> sentinels = environment.getTopology()
			.getNodes(RedisNodeRole.SENTINEL)
			.stream()
			.map(node -> RedisNodeAddress.of(node.getClientEndpoint().getHost(), node.getClientEndpoint().getPort()))
			.collect(Collectors.toList());
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("sentinel-fault", RedisMode.SENTINEL)
			.nodes(sentinels)
			.sentinel(SentinelSettings.of(environment.getTopology().getMasterName(), sentinels, null))
			.commandTimeout(Duration.ofSeconds(2))
			.keyPrefix("fault-sentinel:")
			.build();
		lettuceResources = DefaultClientResources.builder()
			.socketAddressResolver(new ContainerSocketAddressResolver(environment.getTopology().addressResolver()))
			.build();
		factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(lettuceResources));
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		EasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(registry, "sentinel-fault",
				MetricsSettings.defaults());
		DefaultEasyRedisClient client = new DefaultEasyRedisClient(factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), CoreContractSerializer.INSTANCE,
				new WorkScopeManager(config.getName()), new BackpressureGuard(config.getCapacity(), config.getName()),
				RetrySettings.defaults(), new BigKeyWarningListener() {
				}, metrics, null);
		try {
			client.string().set("before", "old-master");
			assertThat(client.string().get("before", String.class)).isEqualTo("old-master");
			double failuresBefore = failureCount(registry);

			environment.faults().disconnect(oldMasterId);
			org.assertj.core.api.Assertions.assertThatThrownBy(() -> client.string().set("during", "rejected"))
				.isInstanceOf(RuntimeException.class);
			environment.faults().reconnect(oldMasterId);
			environment.faults().killMaster();
			int failures = awaitCommand(client, "after", "new-master", 90);
			assertThat(failureCount(registry)).isGreaterThanOrEqualTo(failuresBefore + 1.0d + failures);
			assertThat(client.string().get("before", String.class)).isEqualTo("old-master");
			assertThat(client.string().get("after", String.class)).isEqualTo("new-master");
			InetSocketAddress announced = RedisProbes.sentinelMaster(
					environment.getTopology().getNodes(RedisNodeRole.SENTINEL).get(0).getClientEndpoint(),
					environment.getTopology().getMasterName(), environment.getConfig().getProbeTimeout());
			RedisEndpoint promoted = environment.getTopology()
				.addressResolver()
				.resolve(new RedisEndpoint(announced.getHostString(), announced.getPort()));
			assertThat(promoted).isNotEqualTo(oldMaster);
		}
		finally {
			client.close();
			factory.close();
			lettuceResources.shutdown();
			environment.close();
		}
	}

	private static int awaitCommand(DefaultEasyRedisClient client, String key, String value, int attempts)
			throws Exception {
		int failures = 0;
		Exception last = null;
		for (int i = 0; i < attempts; i++) {
			try {
				client.string().set(key, value);
				return failures;
			}
			catch (Exception ex) {
				failures++;
				last = ex;
				Thread.sleep(1000L);
			}
		}
		throw new AssertionError("The same client did not discover the promoted Sentinel master", last);
	}

	private static double failureCount(MeterRegistry registry) {
		double count = 0;
		for (io.micrometer.core.instrument.Timer timer : registry.find(EasyRedisMeters.COMMAND_DURATION).timers()) {
			String outcome = timer.getId().getTag("outcome");
			if ("sentinel-fault".equals(timer.getId().getTag("instance"))
					&& ("failure".equals(outcome) || "unknown".equals(outcome))) {
				count += timer.count();
			}
		}
		return count;
	}

	@AfterAll
	static void closeAfterFailure() {
		if (factory != null) {
			factory.close();
		}
		if (lettuceResources != null) {
			lettuceResources.shutdown();
		}
		if (environment != null) {
			environment.close();
		}
	}

}

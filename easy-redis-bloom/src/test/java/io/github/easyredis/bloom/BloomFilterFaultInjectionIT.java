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
package io.github.easyredis.bloom;

import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.exception.EasyRedisException;
import io.github.easyredis.core.exception.ResultUnknownException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Redis and real OS process fault contracts. */
class BloomFilterFaultInjectionIT {

	private static final String JAVA_BINARY = System.getProperty("java.home")
			+ (System.getProperty("os.name").toLowerCase().contains("win") ? "\\bin\\java.exe" : "/bin/java");

	@Test
	void processKilledDuringDualWriteIsRecoveredByAnotherProcess(@TempDir Path directory) throws Exception {
		String name = "{bf:process-dual}.users";
		Path stage = directory.resolve("stage.txt");
		try (Fixture fixture = new Fixture(false)) {
			try (BloomFilter filter = BloomFilters.open(fixture.client, name, BloomFilterSettings.of(100, 0.05))) {
				filter.add("baseline");
				RedisEndpoint endpoint = fixture.environment.getTopology().getMaster().getClientEndpoint();
				Process process = new ProcessBuilder(JAVA_BINARY, "-cp", System.getProperty("java.class.path"),
						BloomRebuildChild.class.getName(), endpoint.getHost(), Integer.toString(endpoint.getPort()),
						name, stage.toString(), "dual-write")
					.start();
				try {
					awaitStage(process, stage, "DUAL_WRITING");
					process.destroyForcibly();
					assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
				}
				finally {
					if (process.isAlive()) {
						process.destroyForcibly();
					}
				}
				BloomFilterRebuild recovered = BloomFilters.rebuild(filter, 1000, 0.01, Duration.ofMillis(100));
				assertThat(recovered.getState()).isEqualTo(BloomFilterState.DUAL_WRITING);
				recovered.addCandidate("baseline");
				recovered.addCandidate("dual-member");
				assertThat(recovered.candidateReady()).isEqualTo(BloomFilterState.CANDIDATE_READY);
				assertThat(recovered.prepareSwitch()).isEqualTo(BloomFilterState.SWITCHING);
				assertThat(recovered.switchActive().getGeneration()).isEqualTo(1);
				assertThat(recovered.awaitRetirement()).isEqualTo(BloomFilterState.ACTIVE);
				assertThat(filter.mightContain("baseline")).isTrue();
				assertThat(filter.mightContain("dual-member")).isTrue();
			}
		}
	}

	@Test
	void processKilledAfterCasRetiresThroughAnotherProcess(@TempDir Path directory) throws Exception {
		String name = "{bf:process-cas}.users";
		Path stage = directory.resolve("stage.txt");
		try (Fixture fixture = new Fixture(false)) {
			try (BloomFilter filter = BloomFilters.open(fixture.client, name, BloomFilterSettings.of(100, 0.05))) {
				filter.add("baseline");
				RedisEndpoint endpoint = fixture.environment.getTopology().getMaster().getClientEndpoint();
				Process process = new ProcessBuilder(JAVA_BINARY, "-cp", System.getProperty("java.class.path"),
						BloomRebuildChild.class.getName(), endpoint.getHost(), Integer.toString(endpoint.getPort()),
						name, stage.toString(), "after-switch")
					.start();
				try {
					awaitStage(process, stage, "AFTER_SWITCH");
					process.destroyForcibly();
					assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
				}
				finally {
					if (process.isAlive()) {
						process.destroyForcibly();
					}
				}
				BloomFilterRebuild recovered = BloomFilters.rebuild(filter, 1000, 0.01, Duration.ofMillis(100));
				assertThat(recovered.getState()).isEqualTo(BloomFilterState.RETIRING);
				assertThat(recovered.awaitRetirement()).isEqualTo(BloomFilterState.ACTIVE);
				assertThat(filter.getMetadata().getGeneration()).isEqualTo(1);
				assertThat(filter.mightContain("baseline")).isTrue();
				assertThat(filter.mightContain("dual-member")).isTrue();
				assertThat(filter.mightContain("after-switch-member")).isTrue();
			}
		}
	}

	@Test
	void redisKillAndInFlightScriptFailureRemainUnknown() throws Exception {
		String name = "{bf:fault}.users";
		try (Fixture fixture = new Fixture(true)) {
			BloomFilter filter = BloomFilters.open(fixture.client, name, BloomFilterSettings.of(100, 0.01));
			filter.add("member");
			try {
				fixture.environment.faults().addLatency("master-0", Duration.ofSeconds(5));
				java.util.concurrent.CompletableFuture<Boolean> query = java.util.concurrent.CompletableFuture
					.supplyAsync(() -> filter.mightContain("member"));
				Thread.sleep(100);
				fixture.environment.faults().partition("master-0");
				assertThatThrownBy(query::join).isInstanceOf(java.util.concurrent.CompletionException.class)
					.hasCauseInstanceOf(ResultUnknownException.class);
			}
			finally {
				fixture.environment.faults().reset();
			}
			fixture.environment.faults().killMaster();
			assertThatThrownBy(() -> filter.add("after-kill")).isInstanceOf(EasyRedisException.class);
			assertThatThrownBy(filter::clear).isInstanceOf(EasyRedisException.class);
		}
	}

	private static void awaitStage(Process process, Path stage, String expected) throws Exception {
		long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (System.nanoTime() < deadline) {
			if (Files.exists(stage) && expected.equals(new String(Files.readAllBytes(stage), StandardCharsets.UTF_8))) {
				assertThat(process.isAlive()).isTrue();
				return;
			}
			if (!process.isAlive()) {
				throw new AssertionError("child exited before stage " + expected + ": " + process.exitValue());
			}
			Thread.sleep(50);
		}
		throw new AssertionError("timed out waiting for child stage " + expected);
	}

	private static final class Fixture implements AutoCloseable {

		private final RedisTestEnvironment environment;

		private final DefaultClientResources lettuceResources;

		private final LettuceConnectionFactory factory;

		private final DefaultEasyRedisClient client;

		private Fixture(boolean toxiproxy) {
			this.environment = RedisTestEnvironment
				.start(RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).toxiproxyEnabled(toxiproxy).build());
			RedisTopology topology = this.environment.getTopology();
			this.lettuceResources = (DefaultClientResources) DefaultClientResources.builder()
				.socketAddressResolver(new TopologySocketAddressResolver(topology))
				.build();
			RedisEndpoint endpoint = topology.getMaster().getClientEndpoint();
			EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("bloom-fault-it", RedisMode.STANDALONE)
				.nodes(Arrays.asList(RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort())))
				.commandTimeout(Duration.ofSeconds(2))
				.build();
			this.factory = new LettuceConnectionFactory(config,
					EasyRedisClientResources.external(this.lettuceResources));
			this.client = new DefaultEasyRedisClient(this.factory, config,
					KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
					new WorkScopeManager(config.getName()),
					new BackpressureGuard(config.getCapacity(), config.getName()), RetrySettings.defaults(),
					new BigKeyWarningListener() {
					});
			this.factory.validate();
		}

		@Override
		public void close() {
			this.client.close();
			this.factory.close();
			this.lettuceResources.shutdown();
			this.environment.close();
		}

	}

	private static final class TopologySocketAddressResolver extends SocketAddressResolver {

		private final RedisTopology topology;

		private TopologySocketAddressResolver(RedisTopology topology) {
			this.topology = topology;
		}

		@Override
		public SocketAddress resolve(RedisURI uri) {
			try {
				RedisEndpoint endpoint = this.topology.addressResolver().resolve(uri.getHost(), uri.getPort());
				return new InetSocketAddress(endpoint.getHost(), endpoint.getPort());
			}
			catch (IllegalArgumentException ex) {
				return super.resolve(uri);
			}
		}

	}

	private enum StringSerializer implements EasyRedisSerializer {

		INSTANCE;

		@Override
		public String serializerId() {
			return "bloom-fault-it-string";
		}

		@Override
		public byte[] serialize(Object obj) {
			return obj.toString().getBytes(StandardCharsets.UTF_8);
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T deserialize(byte[] bytes, Type type) {
			return bytes == null ? null : (T) new String(bytes, StandardCharsets.UTF_8);
		}

	}

}

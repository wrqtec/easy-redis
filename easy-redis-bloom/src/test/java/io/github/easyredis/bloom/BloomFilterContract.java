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
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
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
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Redis Bloom contract shared by standalone and clustered deployments. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class BloomFilterContract {

	private RedisTestEnvironment environment;

	private DefaultClientResources lettuceResources;

	private LettuceConnectionFactory factory;

	private DefaultEasyRedisClient client;

	protected abstract RedisDeploymentMode deploymentMode();

	@BeforeAll
	void start() {
		this.environment = RedisTestEnvironment.start(RedisTestConfig.builder(deploymentMode()).build());
		RedisTopology topology = this.environment.getTopology();
		this.lettuceResources = (DefaultClientResources) DefaultClientResources.builder()
			.socketAddressResolver(new TopologySocketAddressResolver(topology))
			.build();
		RedisMode mode = RedisMode.valueOf(topology.getMode().name());
		List<RedisNodeAddress> nodes = topology.getNodes(RedisNodeRole.MASTER).stream().map((node) -> {
			RedisEndpoint endpoint = node.getClientEndpoint();
			return RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort());
		}).collect(Collectors.toList());
		EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder("bloom-it", mode)
			.nodes(nodes)
			.commandTimeout(Duration.ofSeconds(5));
		if (mode == RedisMode.CLUSTER) {
			builder.cluster(ClusterSettings.defaults());
		}
		EasyRedisInstanceConfig config = builder.build();
		this.factory = new LettuceConnectionFactory(config, EasyRedisClientResources.external(this.lettuceResources));
		this.client = new DefaultEasyRedisClient(this.factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
				new WorkScopeManager(config.getName()), new BackpressureGuard(config.getCapacity(), config.getName()),
				RetrySettings.defaults(), new BigKeyWarningListener() {
				});
		this.factory.validate();
	}

	@AfterAll
	void stop() {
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
	void metadataPersistsAndDifferentInterpretationIsRejected() {
		String name = "{bf:metadata}.users";
		BloomFilterSettings settings = BloomFilterSettings.of(1000, 0.01, 2);
		try (BloomFilter filter = BloomFilters.open(this.client, name, settings)) {
			assertThat(filter.getMetadata().getNumBits()).isEqualTo(9586);
			assertThat(filter.getMetadata().getGeneration()).isEqualTo(2);
			filter.add("alice");
		}
		try (BloomFilter reopened = BloomFilters.open(this.client, name, settings)) {
			assertThat(reopened.mightContain("alice")).isTrue();
			assertThat(reopened.estimatedInsertions()).isPositive();
		}
		assertThatThrownBy(() -> BloomFilters.open(this.client, name, BloomFilterSettings.of(1000, 0.02, 2)))
			.isInstanceOf(BloomConfigurationException.class);
		assertThatThrownBy(() -> BloomFilters.open(this.client, name, BloomFilterSettings.of(1000, 0.01, 3)))
			.isInstanceOf(BloomConfigurationException.class);
	}

	@Test
	void addClearAndCapacityStatisticsAreReal() {
		try (BloomFilter filter = BloomFilters.open(this.client, "{bf:basic}.users", BloomFilterSettings.of(1, 0.01))) {
			BloomFilterAddResult first = filter.add("alice");
			assertThat(first.isBitsChanged()).isTrue();
			assertThat(first.isCapacityExceeded()).isTrue();
			long count = filter.estimatedInsertions();
			assertThat(filter.add("alice").isBitsChanged()).isFalse();
			assertThat(filter.estimatedInsertions()).isEqualTo(count);
			assertThat(filter.mightContain("alice".getBytes(StandardCharsets.UTF_8))).isTrue();
			filter.clear();
			assertThat(filter.estimatedInsertions()).isZero();
			assertThat(filter.mightContain("alice")).isFalse();
			filter.add("bob");
			assertThat(filter.mightContain("bob")).isTrue();
		}
	}

	@Test
	void falsePositiveSampleHasNoFalseNegativesAndBoundedRate() {
		int capacity = 500;
		try (BloomFilter filter = BloomFilters.open(this.client, "{bf:sample}.users",
				BloomFilterSettings.of(capacity, 0.01))) {
			for (int index = 0; index < capacity; index++) {
				filter.add("member-" + index);
			}
			for (int index = 0; index < capacity; index++) {
				assertThat(filter.mightContain("member-" + index)).as("inserted member %s", index).isTrue();
			}
			int candidates = 5000;
			int falsePositives = 0;
			for (int index = 0; index < candidates; index++) {
				if (filter.mightContain("absent-" + index)) {
					falsePositives++;
				}
			}
			double rate = falsePositives / (double) candidates;
			assertThat(rate).as("deterministic false-positive sample, positives=%s", falsePositives).isLessThan(0.05);
			assertThat(filter.estimatedInsertions())
				.as("new bits are an upper-bound approximation of inserted elements")
				.isBetween(1L, (long) capacity * filter.getMetadata().getNumHashFunctions());
		}
	}

	@Test
	void onlineRebuildDoubleWritesAndRefreshesOldReadersWithoutFalseNegatives() throws Exception {
		String name = "{bf:rebuild}.users";
		BloomFilterSettings original = BloomFilterSettings.of(100, 0.05, 1);
		try (BloomFilter filter = BloomFilters.open(this.client, name, original);
				BloomFilter oldReader = BloomFilters.open(this.client, name, original)) {
			for (int index = 0; index < 100; index++) {
				filter.add("member-" + index);
			}
			BloomFilterRebuild rebuild = BloomFilters.rebuild(filter, 1000, 0.01, Duration.ofMillis(100));
			assertThatThrownBy(() -> rebuild.begin(1)).isInstanceOf(BloomUsageException.class);
			assertThat(rebuild.begin(1024 * 1024)).isEqualTo(BloomFilterState.BUILDING);
			assertThat(oldReader.mightContain("member-1")).isTrue();
			assertThat(rebuild.startDualWrite()).isEqualTo(BloomFilterState.DUAL_WRITING);
			assertThatThrownBy(filter::clear).isInstanceOf(BloomUsageException.class);

			// A new controller must recover the persisted DUAL state after a
			// crash/restart.
			BloomFilterRebuild recovered = BloomFilters.rebuild(filter, 1000, 0.01, Duration.ofMillis(100));
			ExecutorService writers = Executors.newSingleThreadExecutor();
			try {
				Future<?> concurrentWrites = writers.submit(() -> {
					for (int index = 0; index < 500; index++) {
						filter.add("writer-" + index);
					}
				});
				for (int index = 0; index < 100; index++) {
					recovered.addCandidate("member-" + index);
				}
				concurrentWrites.get();
			}
			finally {
				writers.shutdownNow();
			}
			assertThat(recovered.candidateReady()).isEqualTo(BloomFilterState.CANDIDATE_READY);
			filter.add("late-writer");
			assertThat(recovered.prepareSwitch()).isEqualTo(BloomFilterState.SWITCHING);
			filter.add("during-switch");
			assertThat(recovered.switchActive().getGeneration()).isEqualTo(2);
			assertThat(recovered.awaitRetirement()).isEqualTo(BloomFilterState.ACTIVE);
			for (int index = 0; index < 500; index++) {
				assertThat(oldReader.mightContain("writer-" + index)).as("writer-%s after CAS", index).isTrue();
			}
			assertThat(oldReader.mightContain("member-1")).isTrue();
			assertThat(oldReader.mightContain("late-writer")).isTrue();
			assertThat(oldReader.mightContain("during-switch")).isTrue();
			assertThat(filter.getMetadata().getGeneration()).isEqualTo(2);
			assertThatThrownBy(() -> BloomFilters.open(this.client, name, original))
				.isInstanceOf(BloomConfigurationException.class);
			try (BloomFilter reopened = BloomFilters.open(this.client, name, BloomFilterSettings.of(1000, 0.01, 2))) {
				assertThat(reopened.mightContain("writer-499")).isTrue();
			}
		}
	}

	@Test
	void rebuildAbortPreservesActiveBitmapAndAllowsResume() {
		String name = "{bf:abort}.users";
		try (BloomFilter filter = BloomFilters.open(this.client, name, BloomFilterSettings.of(100, 0.01))) {
			filter.add("one");
			filter.add("two");
			BloomFilterRebuild first = BloomFilters.rebuild(filter, 1000, 0.01, Duration.ofMillis(50));
			first.begin(1024 * 1024);
			first.startDualWrite();
			first.addCandidate("one");
			assertThat(first.abortBeforeSwitch()).isEqualTo(BloomFilterState.ACTIVE);
			assertThat(filter.mightContain("one")).isTrue();
			assertThat(filter.mightContain("two")).isTrue();

			BloomFilterRebuild resumed = BloomFilters.rebuild(filter, 1000, 0.01, Duration.ofMillis(50));
			resumed.begin(1024 * 1024);
			resumed.startDualWrite();
			resumed.addCandidate("one");
			resumed.addCandidate("two");
			resumed.candidateReady();
			resumed.prepareSwitch();
			resumed.switchActive();
			assertThat(resumed.awaitRetirement()).isEqualTo(BloomFilterState.ACTIVE);
			assertThat(filter.mightContain("one")).isTrue();
			assertThat(filter.mightContain("two")).isTrue();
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
			return "bloom-it-string";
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

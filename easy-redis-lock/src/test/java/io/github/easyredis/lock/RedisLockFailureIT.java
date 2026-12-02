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
package io.github.easyredis.lock;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.RedisAddressResolver;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisProbes;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ER-205 real-infrastructure faults, bound only by the {@code docker-verify} Failsafe
 * profile. Docker absence is a fixture startup failure, never a skip or a mock. The
 * Sentinel assertion deliberately does not require fencing tokens to increase across
 * asynchronous failover: rollback is a documented possibility.
 */
public class RedisLockFailureIT {

	@Test
	void sentinelFailoverAllowsReacquisitionWithoutAssumingFenceMonotonicity() throws Exception {
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.SENTINEL).toxiproxyEnabled(true).build();
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(config)) {
			RedisTopology topology = environment.getTopology();
			RedisEndpoint originalMaster = topology.getMaster().getClientEndpoint();
			try (RealClient first = RealClient.open(topology)) {
				LockHandle old = first.manager
					.tryAcquire("sentinel-failover", Duration.ofSeconds(2),
							LockOptions.fixedLease(Duration.ofSeconds(1)).withFencing())
					.orElseThrow(() -> new AssertionError("initial Sentinel acquisition failed"));
				assertThat(old.getFencingToken()).isPositive();
				environment.faults().killMaster();
				awaitPromotedMaster(environment, originalMaster);
				try (RealClient successor = RealClient.openWhenReady(topology,
						environment.getConfig().getStartupTimeout())) {
					LockHandle acquired = successor.manager
						.tryAcquire("sentinel-failover", Duration.ofSeconds(10),
								LockOptions.fixedLease(Duration.ofSeconds(2)).withFencing())
						.orElseThrow(() -> new AssertionError("post-failover acquisition failed"));
					assertThat(acquired.getFencingToken()).isPositive();
					acquired.close();
				}
			}
		}
	}

	@Test
	void killedRedisProcessMakesFurtherAcquisitionFailClosed() throws Exception {
		RedisTestConfig config = RedisTestConfig.builder(RedisDeploymentMode.STANDALONE).toxiproxyEnabled(true).build();
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(config);
				RealClient client = RealClient.open(environment.getTopology())) {
			client.manager
				.tryAcquire("process-crash", Duration.ofSeconds(2), LockOptions.fixedLease(Duration.ofSeconds(2)))
				.orElseThrow(() -> new AssertionError("initial acquisition failed"));
			environment.faults().killMaster();
			assertThatThrownBy(() -> client.manager.tryAcquire("after-crash", Duration.ofMillis(200),
					LockOptions.fixedLease(Duration.ofSeconds(1))))
				.isInstanceOf(EasyRedisLockException.class);
		}
	}

	@Test
	void realOperatingSystemProcessesDoNotOverlapCriticalSections() throws Exception {
		Path directory = Files.createTempDirectory("easy-redis-lock-it");
		try (RedisTestEnvironment environment = RedisTestEnvironment.start(RedisDeploymentMode.STANDALONE)) {
			RedisEndpoint endpoint = environment.getTopology().getMaster().getClientEndpoint();
			Path firstResult = directory.resolve("first.properties");
			Path secondResult = directory.resolve("second.properties");
			Process first = startChild(endpoint, firstResult, directory.resolve("first.log").toFile());
			Process second = startChild(endpoint, secondResult, directory.resolve("second.log").toFile());
			assertThat(first.waitFor(30, TimeUnit.SECONDS)).as("first lock process timed out").isTrue();
			assertThat(second.waitFor(30, TimeUnit.SECONDS)).as("second lock process timed out").isTrue();
			assertThat(first.exitValue()).as("first child; see first.log").isZero();
			assertThat(second.exitValue()).as("second child; see second.log").isZero();
			Interval firstInterval = readInterval(firstResult);
			Interval secondInterval = readInterval(secondResult);
			assertThat(firstInterval.end <= secondInterval.start || secondInterval.end <= firstInterval.start)
				.as("critical sections must not overlap: %s / %s", firstInterval, secondInterval)
				.isTrue();
		}
	}

	private static Process startChild(RedisEndpoint endpoint, Path result, File log) throws Exception {
		String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
		String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
		ProcessBuilder builder = new ProcessBuilder(java, "-cp", classPath, ProcessChild.class.getName(),
				endpoint.getHost(), Integer.toString(endpoint.getPort()), result.toString());
		builder.redirectErrorStream(true);
		builder.redirectOutput(log);
		return builder.start();
	}

	private static Interval readInterval(Path path) throws Exception {
		Properties values = new Properties();
		try (java.io.InputStream input = Files.newInputStream(path)) {
			values.load(input);
		}
		return new Interval(Long.parseLong(values.getProperty("start")), Long.parseLong(values.getProperty("end")));
	}

	private static void awaitPromotedMaster(RedisTestEnvironment environment, RedisEndpoint original) throws Exception {
		RedisTopology topology = environment.getTopology();
		RedisEndpoint sentinel = topology.getNodes(RedisNodeRole.SENTINEL).get(0).getClientEndpoint();
		AtomicReference<RedisEndpoint> promoted = new AtomicReference<>();
		AtomicReference<String> lastProbe = new AtomicReference<>("not queried");
		awaitCondition(() -> {
			try {
				InetSocketAddress address = RedisProbes.sentinelMaster(sentinel, topology.getMasterName(),
						environment.getConfig().getProbeTimeout());
				RedisEndpoint announced = new RedisEndpoint(address.getHostString(), address.getPort());
				RedisEndpoint mapped = topology.addressResolver().resolve(announced);
				lastProbe.set("announced=" + announced + ", mapped=" + mapped);
				if (!original.equals(mapped)
						&& RedisProbes.ping(mapped, environment.getConfig().getProbeTimeout()).isSuccessful()) {
					promoted.set(mapped);
					return true;
				}
			}
			catch (RuntimeException ex) {
				lastProbe.set(ex.toString());
				// Sentinel may itself be mid-election; retry within the bounded window.
			}
			return false;
		}, environment.getConfig().getStartupTimeout(), "Sentinel did not promote a reachable master", lastProbe);
		assertThat(promoted.get()).isNotNull();
	}

	private static void awaitCondition(BooleanSupplier condition, Duration timeout, String message,
			AtomicReference<String> details) throws Exception {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
			Thread.sleep(100);
		}
		assertThat(condition.getAsBoolean()).as(message + "; last probe=" + details.get()).isTrue();
	}

	/** Child entry point used by the real multi-process test. */
	public static final class ProcessChild {

		private ProcessChild() {
		}

		public static void main(String[] args) throws Exception {
			Path result = java.nio.file.Paths.get(args[2]);
			try (RealClient client = RealClient.openStandalone(args[0], Integer.parseInt(args[1]))) {
				LockHandle handle = client.manager
					.tryAcquire("real-process", Duration.ofSeconds(15), LockOptions.fixedLease(Duration.ofSeconds(3)))
					.orElseThrow(() -> new AssertionError("child could not acquire real-process lock"));
				long start = System.currentTimeMillis();
				Thread.sleep(150);
				long end = System.currentTimeMillis();
				handle.close();
				Files.write(result, Arrays.asList("start=" + start, "end=" + end), StandardCharsets.UTF_8);
			}
		}

	}

	private static final class Interval {

		private final long start;

		private final long end;

		Interval(long start, long end) {
			this.start = start;
			this.end = end;
		}

		@Override
		public String toString() {
			return this.start + ".." + this.end;
		}

	}

	private static final class TopologySocketAddressResolver extends SocketAddressResolver {

		private final RedisAddressResolver delegate;

		TopologySocketAddressResolver(RedisAddressResolver delegate) {
			this.delegate = delegate;
		}

		@Override
		public SocketAddress resolve(RedisURI redisURI) {
			try {
				RedisEndpoint endpoint = this.delegate.resolve(redisURI.getHost(), redisURI.getPort());
				return new InetSocketAddress(endpoint.getHost(), endpoint.getPort());
			}
			catch (IllegalArgumentException ex) {
				return super.resolve(redisURI);
			}
		}

	}

	private static final class RealClient implements AutoCloseable {

		private final DefaultClientResources lettuceResources;

		private final LettuceConnectionFactory factory;

		private final DefaultEasyRedisClient client;

		private final EasyRedisLock manager;

		private RealClient(DefaultClientResources lettuceResources, EasyRedisInstanceConfig config) {
			this.lettuceResources = lettuceResources;
			EasyRedisClientResources resources = EasyRedisClientResources.external(lettuceResources);
			this.factory = new LettuceConnectionFactory(config, resources);
			this.client = new DefaultEasyRedisClient(this.factory, config,
					KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
					new WorkScopeManager(config.getName()),
					new BackpressureGuard(config.getCapacity(), config.getName()), RetrySettings.defaults(),
					new BigKeyWarningListener() {
					});
			this.manager = EasyRedisLocks.create(this.client);
		}

		static RealClient open(RedisTopology topology) {
			DefaultClientResources resources = (DefaultClientResources) DefaultClientResources.builder()
				.socketAddressResolver(new TopologySocketAddressResolver(topology.addressResolver()))
				.build();
			return open(resources, config(topology));
		}

		private static RealClient open(DefaultClientResources resources, EasyRedisInstanceConfig config) {
			RealClient realClient = null;
			try {
				realClient = new RealClient(resources, config);
				realClient.factory.validate();
				return realClient;
			}
			catch (RuntimeException | Error ex) {
				if (realClient != null) {
					realClient.close();
				}
				else {
					resources.shutdown();
				}
				throw ex;
			}
		}

		static RealClient openWhenReady(RedisTopology topology, Duration timeout) {
			long deadline = System.nanoTime() + timeout.toNanos();
			RuntimeException last = null;
			while (System.nanoTime() < deadline) {
				try {
					return open(topology);
				}
				catch (RuntimeException ex) {
					last = ex;
					try {
						Thread.sleep(100);
					}
					catch (InterruptedException interrupted) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException("interrupted while waiting for the promoted Sentinel master",
								interrupted);
					}
				}
			}
			throw new IllegalStateException("Lettuce did not discover the promoted Sentinel master in time", last);
		}

		static RealClient openStandalone(String host, int port) {
			DefaultClientResources resources = (DefaultClientResources) DefaultClientResources.builder().build();
			EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("process-child", RedisMode.STANDALONE)
				.nodes(Arrays.asList(RedisNodeAddress.of(host, port)))
				.commandTimeout(Duration.ofSeconds(2))
				.build();
			return open(resources, config);
		}

		private static EasyRedisInstanceConfig config(RedisTopology topology) {
			RedisMode mode = RedisMode.valueOf(topology.getMode().name());
			EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder("lock-fault-it", mode)
				.commandTimeout(Duration.ofSeconds(2));
			if (mode == RedisMode.SENTINEL) {
				List<RedisNodeAddress> sentinels = new ArrayList<>();
				for (io.github.easyredis.testsupport.redis.RedisNode node : topology.getNodes(RedisNodeRole.SENTINEL)) {
					sentinels.add(RedisNodeAddress.of(node.getClientEndpoint().getHost(),
							node.getClientEndpoint().getPort()));
				}
				builder.nodes(sentinels).sentinel(SentinelSettings.of(topology.getMasterName(), sentinels, null));
			}
			else {
				RedisEndpoint endpoint = topology.getMaster().getClientEndpoint();
				builder.nodes(Arrays.asList(RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort())));
			}
			return builder.build();
		}

		@Override
		public void close() {
			this.manager.close();
			this.client.close();
			this.factory.close();
			try {
				// Lettuce exposes Netty's Future as the shutdown return type. Reflection
				// keeps
				// that transport implementation detail out of this module's test
				// bytecode.
				this.lettuceResources.getClass().getMethod("shutdown").invoke(this.lettuceResources);
			}
			catch (ReflectiveOperationException ex) {
				throw new IllegalStateException("Lettuce resources did not shut down", ex);
			}
		}

	}

	private enum StringSerializer implements EasyRedisSerializer {

		INSTANCE;

		@Override
		public String serializerId() {
			return "lock-it-string";
		}

		@Override
		public byte[] serialize(Object obj) {
			return obj.toString().getBytes(StandardCharsets.UTF_8);
		}

		@Override
		public <T> T deserialize(byte[] bytes, java.lang.reflect.Type type) {
			if (type != String.class) {
				throw new UnsupportedOperationException("lock integration tests only deserialize script strings");
			}
			return (T) new String(bytes, StandardCharsets.UTF_8);
		}

	}

}

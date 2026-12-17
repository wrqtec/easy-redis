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
package io.github.easyredis.autoconfigure.boot2;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.spec.SpecConverter;
import io.github.easyredis.core.generation.GenerationReadiness;
import io.github.easyredis.core.generation.GenerationRoutingClient;
import io.github.easyredis.core.instance.InstanceRegistry;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.DefaultEasyRedisRefreshPort;
import io.github.easyredis.core.refresh.EasyRedisInstanceRefresher;
import io.github.easyredis.core.refresh.EasyRedisRefreshEvent;
import io.github.easyredis.core.refresh.EasyRedisRefreshResult;
import io.github.easyredis.core.resilience.RedisCommandContext;
import io.github.easyredis.core.resilience.RedisCommandExecutor;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.core.transport.SharedClientResources;
import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.resource.ClientResources;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for the Boot 2 refresh assembly. No Redis server is required.
 */
class EasyRedisRefreshAutoConfigurationTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(EasyRedisAutoConfiguration.class,
				EasyRedisRefreshAutoConfiguration.class, EasyRedisJacksonConfiguration.class))
		.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399",
				"easy.redis.command-timeout=1s", "easy.redis.client-resources.io-threads=2");

	@Test
	void generationRefreshPublishesNewPhysicalGeneration() {
		this.runner.withPropertyValues("easy.redis.refresh.generation-enabled=true")
			.withUserConfiguration(CaptureFactoryConfiguration.class, GenerationConfiguration.class)
			.run(context -> {
				DefaultEasyRedisRefreshPort port = context.getBean(DefaultEasyRedisRefreshPort.class);
				CaptureFactoryConfiguration capture = context.getBean(CaptureFactoryConfiguration.class);
				EasyRedisClient client = context.getBean("easyRedisClient", EasyRedisClient.class);
				assertThat(client).isInstanceOf(GenerationRoutingClient.class);
				GenerationRoutingClient router = (GenerationRoutingClient) client;
				assertThat(router.currentGeneration()).isZero();
				LettuceConnectionFactory initial = capture.factory.get();
				assertThat(initial).isNotNull();

				EasyRedisRefreshResult result = port.refresh(configuration(3));

				assertThat(result.isSuccess()).isTrue();
				assertThat(router.currentGeneration()).isEqualTo(1);
				client.string().set("key", "value");
				assertThat(capture.factory.get()).isNotSameAs(initial);
				assertThat(currentLettuceTimeout(capture.factory.get())).isEqualTo(Duration.ofSeconds(3));
			});
	}

	@Test
	void generationParticipantFailurePublishesFreshRollbackGeneration() {
		this.runner.withPropertyValues("easy.redis.refresh.generation-enabled=true")
			.withUserConfiguration(CaptureFactoryConfiguration.class, GenerationConfiguration.class)
			.run(context -> {
				DefaultEasyRedisRefreshPort port = context.getBean(DefaultEasyRedisRefreshPort.class);
				GenerationRoutingClient router = (GenerationRoutingClient) context.getBean("easyRedisClient",
						EasyRedisClient.class);
				List<String> calls = new ArrayList<>();
				port.register("default", recorder("failing", calls, true));

				EasyRedisRefreshResult result = port.refresh(configuration(3));

				assertThat(result.isSuccess()).isFalse();
				assertThat(router.currentGeneration()).isEqualTo(2);
				router.string().set("key", "value");
				assertThat(calls).containsExactly("apply:failing", "rollback:failing");
			});
	}

	@Test
	void generationRoutingIsOptIn() {
		this.runner.run(context -> {
			assertThat(context.getBean("easyRedisClient", EasyRedisClient.class))
				.isInstanceOf(DefaultEasyRedisClient.class);
			EasyRedisRefreshProperties properties = context.getBean(EasyRedisRefreshProperties.class);
			assertThat(properties.isGenerationEnabled()).isFalse();
			assertThat(properties.getGenerationMaxRetention()).isEqualTo(Duration.ofSeconds(30));
		});
	}

	@Test
	void whitelistUpdateRebindsEnvironmentAndReachesLettuceWithoutRedis() {
		this.runner.withUserConfiguration(CaptureFactoryConfiguration.class).run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(EasyRedisClient.class)).isNotNull();
			CaptureFactoryConfiguration capture = context.getBean(CaptureFactoryConfiguration.class);
			Map<String, Object> values = new HashMap<>();
			values.put("easy.redis.command-timeout", "3s");
			values.put("easy.redis.slow-log.threshold", "25ms");
			addRuntimeProperties(context, values);

			EasyRedisRefreshResult result = context.getBean(EasyRedisRefreshTrigger.class).refresh();

			assertThat(result.isSuccess()).isTrue();
			assertThat(result.isChanged()).isTrue();
			assertThat(result.getEvent().getChangedKeys()).containsExactlyInAnyOrder("default.commandTimeout",
					"default.slowLog.threshold");
			assertThat(result.getCurrentConfig().getInstance("default").getSlowLog().getThreshold())
				.isEqualTo(Duration.ofMillis(25));
			assertThat(currentLettuceTimeout(capture.factory.get())).isEqualTo(Duration.ofSeconds(3));
		});
	}

	@Test
	void springCloudEnvironmentChangeEventTriggersRefreshAndPublishesOutcome() {
		this.runner.run(context -> {
			List<EasyRedisRefreshEvent> events = new CopyOnWriteArrayList<>();
			context.addApplicationListener((ApplicationListener<ApplicationEvent>) event -> {
				if (event instanceof PayloadApplicationEvent
						&& ((PayloadApplicationEvent<?>) event).getPayload() instanceof EasyRedisRefreshEvent) {
					events.add((EasyRedisRefreshEvent) ((PayloadApplicationEvent<?>) event).getPayload());
				}
			});
			Map<String, Object> values = new HashMap<>();
			values.put("easy.redis.command-timeout", "4s");
			addRuntimeProperties(context, values);

			context.publishEvent(new EnvironmentChangeEvent(Collections.singleton("easy.redis.command-timeout")));

			assertThat(context.getBean(DefaultEasyRedisRefreshPort.class)
				.getRegistryConfig()
				.getInstance("default")
				.getCommandTimeout()).isEqualTo(Duration.ofSeconds(4));
			assertThat(events).hasSize(1);
			assertThat(events.get(0).getStatus()).isEqualTo(EasyRedisRefreshEvent.Status.UPDATED);
		});
	}

	@Test
	void forbiddenEnvironmentChangeFailsFastAndRetainsPublishedSnapshot() {
		this.runner.run(context -> {
			DefaultEasyRedisRefreshPort port = context.getBean(DefaultEasyRedisRefreshPort.class);
			AtomicInteger applies = new AtomicInteger();
			port.register("default", new EasyRedisInstanceRefresher() {
				@Override
				public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
					applies.incrementAndGet();
				}
			});
			EasyRedisRegistryConfig previous = port.getRegistryConfig();
			Map<String, Object> values = new HashMap<>();
			values.put("easy.redis.key-prefix", "forbidden:");
			addRuntimeProperties(context, values);

			EasyRedisRefreshResult result = port.refresh();

			assertThat(result.isSuccess()).isFalse();
			assertThat(result.getEvent().getStatus()).isEqualTo(EasyRedisRefreshEvent.Status.FAILED);
			assertThat(result.getEvent().getFailureMessage()).contains("ER-CFG-014");
			assertThat(port.getRegistryConfig()).isSameAs(previous);
			assertThat(applies).hasValue(0);
		});
	}

	@Test
	void concurrentCandidatesAreSerializedThroughBootPort() throws Exception {
		this.runner.run(context -> {
			DefaultEasyRedisRefreshPort port = context.getBean(DefaultEasyRedisRefreshPort.class);
			AtomicInteger applies = new AtomicInteger();
			port.register("default", new EasyRedisInstanceRefresher() {
				@Override
				public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
					applies.incrementAndGet();
				}
			});
			int count = 8;
			ExecutorService executor = Executors.newFixedThreadPool(count);
			CountDownLatch ready = new CountDownLatch(count);
			CountDownLatch start = new CountDownLatch(1);
			List<Future<EasyRedisRefreshResult>> futures = new ArrayList<>();
			List<Long> sequences = new ArrayList<>();
			try {
				for (int i = 0; i < count; i++) {
					long seconds = i + 2L;
					futures.add(executor.submit(() -> {
						ready.countDown();
						start.await(5, TimeUnit.SECONDS);
						return port.refresh(configuration(seconds));
					}));
				}
				assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
				start.countDown();
				for (Future<EasyRedisRefreshResult> future : futures) {
					EasyRedisRefreshResult result = future.get(15, TimeUnit.SECONDS);
					assertThat(result.isSuccess()).isTrue();
					sequences.add(result.getEvent().getSequence());
				}
			}
			finally {
				executor.shutdownNow();
			}
			assertThat(applies).hasValue(count);
			assertThat(sequences).containsExactlyInAnyOrderElementsOf(sequenceRange(count));
		});
	}

	@Test
	void participantFailureRollsBackEveryAppliedParticipant() {
		this.runner.run(context -> {
			DefaultEasyRedisRefreshPort port = context.getBean(DefaultEasyRedisRefreshPort.class);
			List<String> calls = new ArrayList<>();
			port.register("default", recorder("first", calls, false));
			port.register("default", recorder("second", calls, true));
			EasyRedisRegistryConfig previous = port.getRegistryConfig();

			EasyRedisRefreshResult result = port.refresh(configuration(5));

			assertThat(result.isSuccess()).isFalse();
			assertThat(result.getEvent().getFailureMessage()).contains("injected apply failure");
			assertThat(calls).containsExactly("apply:first", "apply:second", "rollback:second", "rollback:first");
			assertThat(port.getRegistryConfig()).isSameAs(previous);
		});
	}

	@Test
	void disabledRefreshKeepsCoreAssemblyAndLazyClientUsable() {
		this.runner.withPropertyValues("easy.redis.refresh.enabled=false").run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context).doesNotHaveBean(DefaultEasyRedisRefreshPort.class);
			assertThat(context).doesNotHaveBean(EasyRedisRefreshTrigger.class);
			assertThat(context).hasSingleBean(EasyRedisRegistryConfig.class);
			assertThat(context).hasSingleBean(InstanceRegistry.class);
			assertThat(context).hasSingleBean(SharedClientResources.class);
			assertThat(context.getBean(EasyRedisClient.class)).isNotNull();
		});
	}

	@Test
	void resourceCommitPublishesCandidateAndBalancesReferences() {
		this.runner.withUserConfiguration(ResourceConfiguration.class).run(context -> {
			DefaultEasyRedisRefreshPort port = context.getBean(DefaultEasyRedisRefreshPort.class);
			SharedClientResources resources = context.getBean(SharedClientResources.class);
			ResourceTracker tracker = context.getBean(ResourceTracker.class);
			assertThat(tracker.initial.getReferences()).isEqualTo(1);
			Map<String, Object> values = new HashMap<>();
			values.put("easy.redis.client-resources.io-threads", "6");
			addRuntimeProperties(context, values);

			EasyRedisRefreshResult result = port.refresh();

			assertThat(result.isSuccess()).isTrue();
			assertThat(tracker.candidates).hasSize(1);
			EasyRedisClientResources candidate = tracker.candidates.get(0);
			assertThat(tracker.initial.getReferences()).isEqualTo(0);
			assertThat(candidate.getReferences()).isEqualTo(1);
			SharedClientResources.Lease lease = resources.acquire();
			assertThat(lease.getResources()).isSameAs(candidate);
			assertThat(candidate.getReferences()).isEqualTo(2);
			lease.close();
			assertThat(candidate.getReferences()).isEqualTo(1);
			resources.close();
			assertThat(candidate.getReferences()).isEqualTo(0);
		});
	}

	@Test
	void participantFailureAbortsPreparedResourcesWithoutLeakingReferences() {
		this.runner.withUserConfiguration(ResourceConfiguration.class).run(context -> {
			DefaultEasyRedisRefreshPort port = context.getBean(DefaultEasyRedisRefreshPort.class);
			SharedClientResources resources = context.getBean(SharedClientResources.class);
			ResourceTracker tracker = context.getBean(ResourceTracker.class);
			port.register("default", recorder("failing", new ArrayList<>(), true));
			EasyRedisRegistryConfig previous = port.getRegistryConfig();
			Map<String, Object> values = new HashMap<>();
			values.put("easy.redis.client-resources.io-threads", "6");
			values.put("easy.redis.command-timeout", "5s");
			addRuntimeProperties(context, values);

			EasyRedisRefreshResult result = port.refresh();

			assertThat(result.isSuccess()).isFalse();
			assertThat(port.getRegistryConfig()).isSameAs(previous);
			assertThat(tracker.initial.getReferences()).isEqualTo(1);
			assertThat(tracker.candidates).hasSize(1);
			assertThat(tracker.candidates.get(0).getReferences()).isEqualTo(0);
			resources.close();
			assertThat(tracker.initial.getReferences()).isEqualTo(0);
		});
	}

	@Test
	void resourcePreparationFailureLeavesCurrentResourcesUntouched() {
		this.runner.withUserConfiguration(ResourceConfiguration.class).run(context -> {
			DefaultEasyRedisRefreshPort port = context.getBean(DefaultEasyRedisRefreshPort.class);
			SharedClientResources resources = context.getBean(SharedClientResources.class);
			ResourceTracker tracker = context.getBean(ResourceTracker.class);
			tracker.failPreparation = true;
			EasyRedisRegistryConfig previous = port.getRegistryConfig();
			Map<String, Object> values = new HashMap<>();
			values.put("easy.redis.client-resources.io-threads", "6");
			addRuntimeProperties(context, values);

			EasyRedisRefreshResult result = port.refresh();

			assertThat(result.isSuccess()).isFalse();
			assertThat(result.getEvent().getFailureMessage()).contains("injected resource creation failure");
			assertThat(port.getRegistryConfig()).isSameAs(previous);
			assertThat(tracker.initial.getReferences()).isEqualTo(1);
			assertThat(tracker.candidates).isEmpty();
			resources.close();
			assertThat(tracker.initial.getReferences()).isEqualTo(0);
		});
	}

	private static void addRuntimeProperties(
			org.springframework.boot.test.context.assertj.AssertableApplicationContext context,
			Map<String, Object> values) {
		context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("runtime", values));
	}

	private static Duration currentLettuceTimeout(LettuceConnectionFactory factory) {
		try {
			Field field = LettuceConnectionFactory.class.getDeclaredField("client");
			field.setAccessible(true);
			AbstractRedisClient client = (AbstractRedisClient) field.get(factory);
			TimeoutOptions.TimeoutSource source = client.getOptions().getTimeoutOptions().getSource();
			return Duration.ofNanos(source.getTimeUnit().toNanos(source.getTimeout(null)));
		}
		catch (ReflectiveOperationException ex) {
			throw new AssertionError("Cannot inspect Lettuce command timeout", ex);
		}
	}

	private static EasyRedisRegistryConfig configuration(long commandTimeoutSeconds) {
		EasyRedisProperties properties = new EasyRedisProperties();
		properties.setMode("standalone");
		properties.setNodes(Collections.singletonList("127.0.0.1:6399"));
		properties.setCommandTimeout(Duration.ofSeconds(commandTimeoutSeconds));
		return SpecConverter.toRegistryConfig(properties);
	}

	private static List<Long> sequenceRange(int count) {
		List<Long> result = new ArrayList<>();
		for (int i = 1; i <= count; i++) {
			result.add((long) i);
		}
		return result;
	}

	private static EasyRedisInstanceRefresher recorder(String name, List<String> calls, boolean fail) {
		return new EasyRedisInstanceRefresher() {
			@Override
			public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				calls.add("apply:" + name);
				if (fail) {
					throw new IllegalStateException("injected apply failure");
				}
			}

			@Override
			public void rollback(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				calls.add("rollback:" + name);
			}
		};
	}

	@Configuration(proxyBeanMethods = false)
	static class GenerationConfiguration {

		@Bean
		GenerationReadiness generationReadiness() {
			return client -> {
			};
		}

		@Bean
		RedisCommandExecutor generationCommandExecutor() {
			return new RedisCommandExecutor() {
				@Override
				public <T> T execute(RedisCommandContext context, Supplier<T> command) {
					return null;
				}

				@Override
				public <T> CompletableFuture<T> executeAsync(RedisCommandContext context,
						Supplier<CompletionStage<T>> command) {
					return CompletableFuture.completedFuture(null);
				}
			};
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class CaptureFactoryConfiguration {

		final AtomicReference<LettuceConnectionFactory> factory = new AtomicReference<>();

		@Bean
		ConnectionFactoryCustomizer captureConnectionFactory() {
			return (instanceName, factory) -> this.factory.set((LettuceConnectionFactory) factory);
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class ResourceConfiguration {

		@Bean
		ResourceTracker resourceTracker() {
			return new ResourceTracker();
		}

		@Bean
		SharedClientResources easyRedisSharedClientResources(EasyRedisRegistryConfig registryConfig,
				ResourceTracker tracker) {
			return SharedClientResources.of(tracker.initial, registryConfig.getClientResources(), tracker::prepare);
		}

	}

	static final class ResourceTracker {

		final EasyRedisClientResources initial = EasyRedisClientResources.external(clientResourcesProxy());

		final List<EasyRedisClientResources> candidates = new CopyOnWriteArrayList<>();

		volatile boolean failPreparation;

		EasyRedisClientResources prepare(ClientResourcesSettings settings) {
			if (this.failPreparation) {
				throw new IllegalStateException("injected resource creation failure");
			}
			EasyRedisClientResources candidate = EasyRedisClientResources.external(clientResourcesProxy());
			this.candidates.add(candidate);
			return candidate;
		}

		private static ClientResources clientResourcesProxy() {
			return (ClientResources) Proxy.newProxyInstance(ResourceTracker.class.getClassLoader(),
					new Class<?>[] { ClientResources.class }, (proxy, method, args) -> null);
		}

	}

}

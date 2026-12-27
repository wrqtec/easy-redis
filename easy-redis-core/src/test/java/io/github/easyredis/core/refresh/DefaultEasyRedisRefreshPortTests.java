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
package io.github.easyredis.core.refresh;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.lettuce.core.resource.ClientResources;

import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.PoolSettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.transport.SharedClientResources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Transaction, whitelist, ordering and notification tests for the refresh port. */
class DefaultEasyRedisRefreshPortTests {

	private final List<DefaultEasyRedisRefreshPort> ports = new ArrayList<>();

	@AfterEach
	void closePorts() {
		this.ports.forEach(DefaultEasyRedisRefreshPort::close);
	}

	@Test
	void updatesInDeclarationOrderAndPublishesOneImmutableSnapshot() {
		DefaultEasyRedisRefreshPort port = port(registry(config("a", 1), config("b", 1)));
		List<String> calls = new ArrayList<>();
		port.register("a", recorder("a", calls, false));
		port.register("b", recorder("b", calls, false));
		EasyRedisRegistryConfig candidate = registry(config("a", 2), config("b", 3));

		EasyRedisRefreshResult result = port.refresh(candidate);

		assertThat(result.isSuccess()).isTrue();
		assertThat(result.getEvent().getStatus()).isEqualTo(EasyRedisRefreshEvent.Status.UPDATED);
		assertThat(calls).containsExactly("apply:a:2", "apply:b:3");
		assertThat(port.getRegistryConfig()).isSameAs(candidate);
		assertThat(port.getInstanceRegistry().get("a").getConfig().getCommandTimeout())
			.isEqualTo(Duration.ofSeconds(2));
		assertThat(result.getEvent().getChangedKeys()).containsExactlyInAnyOrder("a.commandTimeout",
				"b.commandTimeout");
	}

	@Test
	void participantFailureRollsBackInReverseIncludingTheFailingParticipant() {
		DefaultEasyRedisRefreshPort port = port(registry(config("a", 1), config("b", 1)));
		List<String> calls = new ArrayList<>();
		port.register("a", recorder("a", calls, false));
		port.register("b", recorder("b", calls, true));
		EasyRedisRegistryConfig previous = port.getRegistryConfig();

		EasyRedisRefreshResult result = port.refresh(registry(config("a", 2), config("b", 3)));

		assertThat(result.isSuccess()).isFalse();
		assertThat(result.getEvent().getStatus()).isEqualTo(EasyRedisRefreshEvent.Status.FAILED);
		assertThat(result.getEvent().getFailureMessage()).contains("injected apply failure");
		assertThat(calls).containsExactly("apply:a:2", "apply:b:3", "rollback:b:1", "rollback:a:1");
		assertThat(port.getRegistryConfig()).isSameAs(previous);
	}

	@Test
	void forbiddenFieldsAndDynamicMembershipFailBeforeAnyParticipant() {
		DefaultEasyRedisRefreshPort port = port(registry(config("default", 1)));
		AtomicInteger applies = new AtomicInteger();
		port.register("default", new EasyRedisInstanceRefresher() {
			@Override
			public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				applies.incrementAndGet();
			}
		});
		EasyRedisInstanceConfig prefixed = EasyRedisInstanceConfig.builder("default", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.keyPrefix("other:")
			.build();

		assertThat(port.refresh(registry(prefixed)).isSuccess()).isFalse();
		assertThat(port.refresh(registry(config("default", 2), config("added", 2))).isSuccess()).isFalse();
		assertThat(applies).hasValue(0);
		assertThat(port.getRegistryConfig().getInstanceNames()).containsExactly("default");
		assertThatThrownBy(() -> port.register("added", recorder("added", new ArrayList<>(), false)))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void passwordChangeFailsBeforeAnyRefresher() {
		DefaultEasyRedisRefreshPort port = port(registry(config("default", 1)));
		AtomicInteger applies = new AtomicInteger();
		port.register("default", new EasyRedisInstanceRefresher() {
			@Override
			public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				applies.incrementAndGet();
			}
		});
		EasyRedisRegistryConfig previous = port.getRegistryConfig();
		EasyRedisInstanceConfig candidate = EasyRedisInstanceConfig.builder("default", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.credentials(Credentials.of(null, "new-password".toCharArray()))
			.build();

		EasyRedisRefreshResult result = port.refresh(registry(candidate));

		assertThat(result.isSuccess()).isFalse();
		assertThat(result.getEvent().getFailureType()).isEqualTo(EasyRedisConfigurationException.class.getName());
		assertThat(result.getEvent().getFailureMessage()).contains("credentials.password", "restart is required");
		assertThat(applies).hasValue(0);
		assertThat(port.getRegistryConfig()).isSameAs(previous);
	}

	@Test
	void dynamicRemovalIsRejectedWithoutPublishingTheSubset() {
		DefaultEasyRedisRefreshPort port = port(registry(config("default", 1), config("archive", 1)));
		EasyRedisRegistryConfig previous = port.getRegistryConfig();

		assertThat(port.refresh(registry(config("default", 2))).isSuccess()).isFalse();
		assertThat(port.getRegistryConfig()).isSameAs(previous);
	}

	@Test
	void invalidCandidateKeepsOldConfigAndPublishesFailure() {
		DefaultEasyRedisRefreshPort port = port(registry(config("default", 1)));
		EasyRedisRegistryConfig previous = port.getRegistryConfig();
		List<EasyRedisRefreshEvent> events = new ArrayList<>();
		port.addListener(events::add);

		EasyRedisRefreshResult result = port.refresh(() -> {
			throw new IllegalArgumentException("invalid timeout");
		});

		assertThat(result.isSuccess()).isFalse();
		assertThat(port.getRegistryConfig()).isSameAs(previous);
		assertThat(events).hasSize(1);
		assertThat(events.get(0).getFailureMessage()).contains("invalid timeout");
	}

	@Test
	void poolAndSlowLogWhitelistIsAppliedButQueueCapacityIsNotHotUpdateable() {
		DefaultEasyRedisRefreshPort port = port(registry(config("default", 1)));
		PoolSettings pool = PoolSettings.builder()
			.maxActive(64)
			.maxIdle(24)
			.minIdle(2)
			.maxWait(Duration.ofSeconds(2))
			.build();
		SlowLogSettings slowLog = SlowLogSettings.builder()
			.threshold(Duration.ofMillis(5))
			.sampleRate(0.5)
			.minIntervalPerCommand(Duration.ofSeconds(1))
			.build();
		EasyRedisInstanceConfig candidate = config("default", 2, pool, slowLog);

		assertThat(port.refresh(registry(candidate)).isSuccess()).isTrue();
		assertThat(port.getRegistryConfig().getInstance("default").getPool().getMaxActive()).isEqualTo(64);

		SlowLogSettings forbidden = SlowLogSettings.builder().queueCapacity(2048).build();
		assertThat(port.refresh(registry(config("default", 2, pool, forbidden))).isSuccess()).isFalse();
		assertThat(port.getRegistryConfig().getInstance("default").getSlowLog().getQueueCapacity()).isEqualTo(1024);
	}

	@Test
	void unchangedCandidateDoesNotCallParticipants() {
		DefaultEasyRedisRefreshPort port = port(registry(config("default", 1)));
		AtomicInteger applies = new AtomicInteger();
		port.register("default", new EasyRedisInstanceRefresher() {
			@Override
			public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				applies.incrementAndGet();
			}
		});

		EasyRedisRefreshResult result = port.refresh(registry(config("default", 1)));

		assertThat(result.isSuccess()).isTrue();
		assertThat(result.isChanged()).isFalse();
		assertThat(result.getEvent().getStatus()).isEqualTo(EasyRedisRefreshEvent.Status.UNCHANGED);
		assertThat(applies).hasValue(0);
	}

	@Test
	void concurrentUpdatesAreSerializedAndObserverFailureDoesNotLoseEvents() throws Exception {
		DefaultEasyRedisRefreshPort port = port(registry(config("default", 1)));
		AtomicInteger applies = new AtomicInteger();
		port.register("default", new EasyRedisInstanceRefresher() {
			@Override
			public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				applies.incrementAndGet();
			}
		});
		List<Long> sequences = Collections.synchronizedList(new ArrayList<>());
		port.addListener(event -> {
			throw new IllegalStateException("observer must be isolated");
		});
		port.addListener(event -> sequences.add(event.getSequence()));
		int count = 16;
		ExecutorService executor = Executors.newFixedThreadPool(count);
		CountDownLatch ready = new CountDownLatch(count);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<EasyRedisRefreshResult>> futures = new ArrayList<>();
		try {
			for (int i = 0; i < count; i++) {
				int seconds = i + 2;
				futures.add(executor.submit(() -> {
					ready.countDown();
					start.await(5, TimeUnit.SECONDS);
					return port.refresh(registry(config("default", seconds)));
				}));
			}
			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			for (Future<EasyRedisRefreshResult> future : futures) {
				assertThat(future.get(10, TimeUnit.SECONDS).isSuccess()).isTrue();
			}
		}
		finally {
			executor.shutdownNow();
		}
		assertThat(applies).hasValue(count);
		assertThat(sequences).containsExactlyInAnyOrderElementsOf(sequenceRange(count));
		assertThat(port.getRegistryConfig().getInstance("default").getCommandTimeout().getSeconds()).isBetween(2L, 17L);
	}

	private static List<Long> sequenceRange(int count) {
		List<Long> result = new ArrayList<>();
		for (int i = 1; i <= count; i++) {
			result.add((long) i);
		}
		return result;
	}

	private DefaultEasyRedisRefreshPort port(EasyRedisRegistryConfig initial) {
		ClientResources external = (ClientResources) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { ClientResources.class }, (proxy, method, args) -> null);
		SharedClientResources resources = SharedClientResources.external(external, ClientResourcesSettings.defaults());
		DefaultEasyRedisRefreshPort port = new DefaultEasyRedisRefreshPort(initial, resources, event -> {
		});
		this.ports.add(port);
		return port;
	}

	private static EasyRedisInstanceRefresher recorder(String name, List<String> calls, boolean fail) {
		return new EasyRedisInstanceRefresher() {
			@Override
			public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				calls.add("apply:" + name + ":" + candidate.getCommandTimeout().getSeconds());
				if (fail) {
					throw new IllegalStateException("injected apply failure");
				}
			}

			@Override
			public void rollback(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				calls.add("rollback:" + name + ":" + previous.getCommandTimeout().getSeconds());
			}
		};
	}

	private static EasyRedisRegistryConfig registry(EasyRedisInstanceConfig... configs) {
		return EasyRedisRegistryConfig.of(Arrays.asList(configs), null);
	}

	private static EasyRedisInstanceConfig config(String name, long timeoutSeconds) {
		return config(name, timeoutSeconds, PoolSettings.defaults(), SlowLogSettings.defaults());
	}

	private static EasyRedisInstanceConfig config(String name, long timeoutSeconds, PoolSettings pool,
			SlowLogSettings slowLog) {
		return EasyRedisInstanceConfig.builder(name, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.commandTimeout(Duration.ofSeconds(timeoutSeconds))
			.pool(pool)
			.slowLog(slowLog)
			.build();
	}

}

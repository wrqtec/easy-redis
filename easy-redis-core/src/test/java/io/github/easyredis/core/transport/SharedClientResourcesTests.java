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
package io.github.easyredis.core.transport;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import io.lettuce.core.resource.ClientResources;

import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.refresh.DefaultEasyRedisRefreshPort;
import io.github.easyredis.core.refresh.EasyRedisInstanceRefresher;
import io.github.easyredis.core.refresh.EasyRedisRefreshResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tests for atomic shared-resource rebuilds and lease ownership. */
class SharedClientResourcesTests {

	@Test
	void commitRetainsOldResourcesUntilEveryInstanceLeaseIsReleased() {
		AtomicInteger shutdowns = new AtomicInteger();
		HolderFactory factory = new HolderFactory(shutdowns);
		ClientResourcesSettings initialSettings = ClientResourcesSettings.defaults();
		SharedClientResources shared = SharedClientResources.of(factory.apply(initialSettings), initialSettings,
				factory);
		EasyRedisClientResources old = factory.holders.get(0);
		SharedClientResources.Lease first = shared.acquire();
		SharedClientResources.Lease second = shared.acquire();
		assertThat(old.getReferences()).isEqualTo(3);

		SharedClientResources.PreparedRebuild prepared = shared.prepare(settings(8));
		EasyRedisClientResources replacement = factory.holders.get(1);
		assertThat(replacement.getReferences()).isEqualTo(1);
		prepared.commit();
		assertThat(old.getReferences()).isEqualTo(2);
		assertThat(old.isShutdown()).isFalse();

		first.close();
		assertThat(old.getReferences()).isEqualTo(1);
		assertThat(old.isShutdown()).isFalse();
		second.close();
		assertThat(old.getReferences()).isZero();
		assertThat(old.isShutdown()).isTrue();
		assertThat(replacement.isShutdown()).isFalse();
		shared.close();
		assertThat(replacement.isShutdown()).isTrue();
	}

	@Test
	void abortDiscardsTheWholeCandidateAndLeavesOldReferencesUntouched() {
		AtomicInteger shutdowns = new AtomicInteger();
		HolderFactory factory = new HolderFactory(shutdowns);
		SharedClientResources shared = SharedClientResources.of(factory.apply(ClientResourcesSettings.defaults()),
				ClientResourcesSettings.defaults(), factory);
		EasyRedisClientResources old = factory.holders.get(0);
		SharedClientResources.Lease lease = shared.acquire();
		SharedClientResources.PreparedRebuild prepared = shared.prepare(settings(9));
		EasyRedisClientResources candidate = factory.holders.get(1);
		prepared.abort();

		assertThat(candidate.getReferences()).isZero();
		assertThat(candidate.isShutdown()).isTrue();
		assertThat(old.getReferences()).isEqualTo(2);
		assertThat(old.isShutdown()).isFalse();
		lease.close();
		shared.close();
	}

	@Test
	void candidateConstructionFailureCannotChangeCurrentResources() {
		AtomicInteger shutdowns = new AtomicInteger();
		HolderFactory factory = new HolderFactory(shutdowns);
		SharedClientResources shared = SharedClientResources.of(factory.apply(ClientResourcesSettings.defaults()),
				ClientResourcesSettings.defaults(), factory);
		SharedClientResources.Lease lease = shared.acquire();
		factory.failNext = true;

		assertThatThrownBy(() -> shared.prepare(settings(10))).isInstanceOf(IllegalStateException.class);
		assertThat(factory.holders).hasSize(1);
		assertThat(factory.holders.get(0).getReferences()).isEqualTo(2);
		lease.close();
		shared.close();
	}

	@Test
	void userProvidedResourcesAreNeverClosed() {
		AtomicInteger shutdowns = new AtomicInteger();
		ClientResources external = (ClientResources) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { ClientResources.class }, (proxy, method, args) -> {
					if (method.getName().equals("shutdown")) {
						shutdowns.incrementAndGet();
					}
					return null;
				});
		SharedClientResources shared = SharedClientResources.external(external, ClientResourcesSettings.defaults());
		SharedClientResources.Lease lease = shared.acquire();
		lease.close();
		shared.close();
		assertThat(shutdowns).hasValue(0);
	}

	void partialInstanceFailureAbortsWholeCandidateAndRetainsOldResources() {
		HolderFactory factory = new HolderFactory(new AtomicInteger());
		ClientResourcesSettings initialSettings = ClientResourcesSettings.defaults();
		SharedClientResources shared = SharedClientResources.of(factory.apply(initialSettings), initialSettings,
				factory);
		EasyRedisClientResources old = factory.holders.get(0);
		EasyRedisRegistryConfig initial = EasyRedisRegistryConfig
			.of(Arrays.asList(instance("default", 1), instance("archive", 1)), null, initialSettings);
		DefaultEasyRedisRefreshPort port = new DefaultEasyRedisRefreshPort(initial, shared, event -> {
		});
		SharedClientResources.Lease liveInstance = shared.acquire();
		port.register("default", new EasyRedisInstanceRefresher() {
			@Override
			public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
			}
		});
		port.register("archive", new EasyRedisInstanceRefresher() {
			@Override
			public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
				throw new IllegalStateException("second instance failed");
			}
		});
		EasyRedisRegistryConfig candidate = EasyRedisRegistryConfig
			.of(Arrays.asList(instance("default", 2), instance("archive", 2)), null, settings(8));

		EasyRedisRefreshResult result = port.refresh(candidate);

		assertThat(result.isSuccess()).isFalse();
		assertThat(factory.holders).hasSize(2);
		EasyRedisClientResources abandoned = factory.holders.get(1);
		assertThat(abandoned.getReferences()).isZero();
		assertThat(abandoned.isShutdown()).isTrue();
		assertThat(old.getReferences()).isEqualTo(2);
		assertThat(old.isShutdown()).isFalse();
		assertThat(port.getRegistryConfig()).isSameAs(initial);
		liveInstance.close();
		port.close();
		assertThat(old.isShutdown()).isTrue();
	}

	private static EasyRedisInstanceConfig instance(String name, long timeoutSeconds) {
		return EasyRedisInstanceConfig.builder(name, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("127.0.0.1", 6379)))
			.commandTimeout(Duration.ofSeconds(timeoutSeconds))
			.build();
	}

	private static ClientResourcesSettings settings(int ioThreads) {
		return ClientResourcesSettings.builder().ioThreads(ioThreads).shutdownQuietPeriod(Duration.ZERO).build();
	}

	private static ClientResources fakeResources() {
		return (ClientResources) Proxy.newProxyInstance(SharedClientResourcesTests.class.getClassLoader(),
				new Class<?>[] { ClientResources.class }, (proxy, method, args) -> {
					if (method.getName().equals("toString")) {
						return "shared-test-resources";
					}
					Class<?> type = method.getReturnType();
					if (type == boolean.class) {
						return false;
					}
					if (type == int.class) {
						return 0;
					}
					if (type == long.class) {
						return 0L;
					}
					return null;
				});
	}

	private static final class HolderFactory implements Function<ClientResourcesSettings, EasyRedisClientResources> {

		private final AtomicInteger shutdowns;

		private final List<EasyRedisClientResources> holders = new ArrayList<>();

		private boolean failNext;

		private HolderFactory(AtomicInteger shutdowns) {
			this.shutdowns = shutdowns;
		}

		@Override
		public EasyRedisClientResources apply(ClientResourcesSettings settings) {
			if (this.failNext) {
				this.failNext = false;
				throw new IllegalStateException("candidate failed");
			}
			EasyRedisClientResources holder = EasyRedisClientResources.owned(SharedClientResourcesTests::fakeResources,
					resources -> this.shutdowns.incrementAndGet());
			this.holders.add(holder);
			return holder;
		}

	}

}

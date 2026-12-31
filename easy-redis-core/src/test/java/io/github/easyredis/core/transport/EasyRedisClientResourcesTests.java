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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.SocketAddressResolver;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.EasyRedisException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link EasyRedisClientResources}.
 *
 * @author Easy Redis contributors
 */
class EasyRedisClientResourcesTests {

	private static ClientResources fakeResources() {
		return (ClientResources) Proxy.newProxyInstance(EasyRedisClientResourcesTests.class.getClassLoader(),
				new Class<?>[] { ClientResources.class }, (proxy, method, args) -> {
					throw new UnsupportedOperationException("test stub");
				});
	}

	@Test
	void ownedResourcesAreCreatedLazilyAndShutDownAtZeroReferences() {
		AtomicInteger creations = new AtomicInteger();
		AtomicInteger shutdowns = new AtomicInteger();
		ClientResources fake = fakeResources();
		EasyRedisClientResources holder = EasyRedisClientResources.owned(() -> {
			creations.incrementAndGet();
			return fake;
		}, resources -> shutdowns.incrementAndGet());

		assertThat(holder.acquire()).isSameAs(fake);
		assertThat(holder.acquire()).isSameAs(fake);
		assertThat(creations).hasValue(1);
		assertThat(holder.getReferences()).isEqualTo(2);

		holder.release();
		assertThat(shutdowns).hasValue(0);
		holder.release();
		assertThat(shutdowns).hasValue(1);
		assertThat(holder.isShutdown()).isTrue();
		assertThat(holder.getReferences()).isZero();
	}

	@Test
	void acquireAfterShutdownFails() {
		EasyRedisClientResources holder = EasyRedisClientResources.owned(EasyRedisClientResourcesTests::fakeResources,
				resources -> {
				});
		holder.acquire();
		holder.release();
		assertThatThrownBy(holder::acquire).isInstanceOf(EasyRedisException.class)
			.hasMessageContaining(EasyRedisErrorCode.CONNECTION_DISCONNECTED.code());
	}

	@Test
	void releasingWithoutAcquireFails() {
		EasyRedisClientResources holder = EasyRedisClientResources.owned(EasyRedisClientResourcesTests::fakeResources,
				resources -> {
				});
		assertThatThrownBy(holder::release).isInstanceOf(EasyRedisException.class)
			.hasMessageContaining(EasyRedisErrorCode.CONNECTION_DISCONNECTED.code());
	}

	@Test
	void externalResourcesAreNeverShutDown() {
		AtomicBoolean closed = new AtomicBoolean();
		ClientResources fake = fakeResources();
		EasyRedisClientResources holder = EasyRedisClientResources.external(fake);
		assertThat(holder.isExternallyManaged()).isTrue();

		holder.acquire();
		holder.release();
		assertThat(closed).isFalse();
		assertThat(holder.isShutdown()).isFalse();
		// external holders stay usable after zero references
		assertThat(holder.acquire()).isSameAs(fake);
	}

	@Test
	void internallyManagedResourcesInstallAndCloseTheCommandTimeoutScheduler() throws Exception {
		SocketAddressResolver resolver = new SocketAddressResolver() {
		};
		EasyRedisClientResources holder = EasyRedisClientResources.owned(ClientResourcesSettings.defaults(), resolver);
		ClientResources resources = holder.acquire();

		assertThat(resources.socketAddressResolver()).isSameAs(resolver);
		assertThat(resources.eventExecutorGroup()).isInstanceOf(CommandTimeoutEventExecutorGroup.class);
		holder.release();

		assertThat(holder.isShutdown()).isTrue();
		assertThat(resources.eventExecutorGroup().isShuttingDown()).isTrue();
	}

	@Test
	void settingsRejectOutOfRangeValues() {
		assertThatThrownBy(() -> ClientResourcesSettings.builder().ioThreads(0).build())
			.hasMessageContaining(EasyRedisErrorCode.CFG_INVALID_CAPACITY.code());
		assertThatThrownBy(() -> ClientResourcesSettings.builder().computationThreads(0).build())
			.hasMessageContaining(EasyRedisErrorCode.CFG_INVALID_CAPACITY.code());
		assertThatThrownBy(() -> ClientResourcesSettings.builder().shutdownTimeout(java.time.Duration.ZERO).build())
			.hasMessageContaining(EasyRedisErrorCode.CFG_INVALID_TIMEOUT.code());
		assertThatThrownBy(
				() -> ClientResourcesSettings.builder().shutdownQuietPeriod(java.time.Duration.ofMillis(-1)).build())
			.hasMessageContaining(EasyRedisErrorCode.CFG_INVALID_TIMEOUT.code());
	}

	@Test
	void settingsDefaultsAreBounded() {
		ClientResourcesSettings settings = ClientResourcesSettings.defaults();
		assertThat(settings.getIoThreads()).isEqualTo(ClientResourcesSettings.DEFAULT_IO_THREADS);
		assertThat(settings.getComputationThreads()).isEqualTo(ClientResourcesSettings.DEFAULT_COMPUTATION_THREADS);
		assertThat(settings.getShutdownTimeout()).isPositive();
		assertThat(settings.getShutdownQuietPeriod().isNegative()).isFalse();
	}

}

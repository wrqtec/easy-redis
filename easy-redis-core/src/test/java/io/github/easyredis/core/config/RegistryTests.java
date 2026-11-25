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
package io.github.easyredis.core.config;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.instance.InstanceContext;
import io.github.easyredis.core.instance.InstanceRegistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link EasyRedisRegistryConfig} primary resolution and
 * {@link InstanceRegistry} lookups (ER-100/ER-101/ER-102).
 */
class RegistryTests {

	private static EasyRedisInstanceConfig instance(String name) {
		return EasyRedisInstanceConfig.builder(name, RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("redis.internal", 6379)))
			.build();
	}

	@Test
	void defaultInstanceBecomesPrimary() {
		EasyRedisRegistryConfig config = EasyRedisRegistryConfig
			.of(Arrays.asList(instance("orders"), instance(InstanceNames.DEFAULT)), null);
		assertThat(config.hasPrimary()).isTrue();
		assertThat(config.hasExplicitPrimary()).isFalse();
		assertThat(config.getPrimaryName()).isEqualTo(InstanceNames.DEFAULT);
	}

	@Test
	void explicitPrimaryWinsOverDefaultFallback() {
		EasyRedisRegistryConfig config = EasyRedisRegistryConfig
			.of(Arrays.asList(instance("orders"), instance(InstanceNames.DEFAULT)), "orders");
		assertThat(config.hasExplicitPrimary()).isTrue();
		assertThat(config.getPrimaryName()).isEqualTo("orders");
	}

	@Test
	void noPrimaryWhenNeitherExplicitNorDefault() {
		EasyRedisRegistryConfig config = EasyRedisRegistryConfig
			.of(Arrays.asList(instance("orders"), instance("payments")), null);
		assertThat(config.hasPrimary()).isFalse();
		assertThatThrownBy(config::getPrimary).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_NO_PRIMARY));
	}

	@Test
	void explicitPrimaryMustExist() {
		assertThatThrownBy(() -> EasyRedisRegistryConfig.of(Collections.singletonList(instance("orders")), "ghost"))
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_PRIMARY_INSTANCE_UNKNOWN));
	}

	@Test
	void duplicateInstanceNamesFail() {
		assertThatThrownBy(
				() -> EasyRedisRegistryConfig.of(Arrays.asList(instance("orders"), instance("orders")), null))
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_DUPLICATE_INSTANCE));
	}

	@Test
	void emptyRegistryFailsWithoutImplicitLocalhost() {
		assertThatThrownBy(() -> EasyRedisRegistryConfig.of(Collections.emptyList(), null))
			.isInstanceOf(EasyRedisConfigurationException.class)
			.hasMessageContaining("never starts with zero");
	}

	@Test
	void reservedNamesAreRejected() {
		assertThatThrownBy(() -> InstanceNames.validate("manager")).isInstanceOfSatisfying(
				EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_RESERVED_INSTANCE_NAME));
		assertThatThrownBy(() -> InstanceNames.validate("Orders")).isInstanceOfSatisfying(
				EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_INSTANCE_NAME));
		assertThatThrownBy(() -> InstanceNames.validate("1cache")).isInstanceOf(EasyRedisConfigurationException.class);
		InstanceNames.validate("order-cache2");
	}

	@Test
	void registryLookupNeverReturnsNull() {
		InstanceRegistry registry = InstanceRegistry
			.of(EasyRedisRegistryConfig.of(Collections.singletonList(instance("orders")), null));
		assertThat(registry.contains("orders")).isTrue();
		assertThat(registry.get("orders").getName()).isEqualTo("orders");
		assertThatThrownBy(() -> registry.get("ghost")).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_UNKNOWN_INSTANCE));
		assertThatThrownBy(registry::getPrimary).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_NO_PRIMARY));
	}

	@Test
	void instanceContextLifecycleAndGeneration() {
		InstanceRegistry registry = InstanceRegistry
			.of(EasyRedisRegistryConfig.of(Collections.singletonList(instance("orders")), null));
		InstanceContext context = registry.get("orders");
		assertThat(context.getState()).isEqualTo(InstanceContext.State.NEW);
		assertThat(context.getGeneration()).isZero();
		assertThat(context.nextGeneration()).isEqualTo(1);
		assertThat(context.transition(InstanceContext.State.NEW, InstanceContext.State.RUNNING)).isTrue();
		assertThat(context.transition(InstanceContext.State.NEW, InstanceContext.State.CLOSING)).isFalse();
		assertThat(context.recordConnectFailure()).isEqualTo(1);
		context.resetConnectFailures();
		assertThat(context.getConsecutiveConnectFailures()).isZero();
	}

}

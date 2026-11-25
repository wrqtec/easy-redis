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
package io.github.easyredis.core.policy;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link TtlPolicy} and {@link BigKeyPolicy}.
 *
 * @author Easy Redis contributors
 */
class PolicyTests {

	@Test
	void ttlPolicyDefaultsToOffAndPreserve() {
		TtlPolicy policy = TtlPolicy.defaults();
		assertThat(policy.getRequireTtl()).isEqualTo(RequireTtlMode.OFF);
		assertThat(policy.getExistingTtl()).isEqualTo(ExistingTtlMode.PRESERVE);
	}

	@Test
	void ttlPolicyRejectsNullModes() {
		assertThatThrownBy(() -> TtlPolicy.of(null, ExistingTtlMode.PRESERVE))
			.isInstanceOf(EasyRedisConfigurationException.class);
		assertThatThrownBy(() -> TtlPolicy.of(RequireTtlMode.OFF, null))
			.isInstanceOf(EasyRedisConfigurationException.class);
	}

	@Test
	void ttlPolicyDefaultsAreShared() {
		assertThat(TtlPolicy.of(RequireTtlMode.OFF, ExistingTtlMode.PRESERVE)).isSameAs(TtlPolicy.defaults());
	}

	@Test
	void bigKeyPolicyDefaultsToWarnWithDocumentedThresholds() {
		BigKeyPolicy policy = BigKeyPolicy.defaults();
		assertThat(policy.getMode()).isEqualTo(BigKeyMode.WARN);
		assertThat(policy.getStringThresholdBytes()).isEqualTo(512L * 1024L);
		assertThat(policy.getCollectionElementThreshold()).isEqualTo(8192L);
	}

	@Test
	void bigKeyPolicyRejectsNonPositiveThresholds() {
		assertThatThrownBy(() -> BigKeyPolicy.builder().stringThresholdBytes(0))
			.isInstanceOf(EasyRedisConfigurationException.class);
		assertThatThrownBy(() -> BigKeyPolicy.builder().collectionElementThreshold(-1))
			.isInstanceOf(EasyRedisConfigurationException.class);
		assertThatThrownBy(() -> BigKeyPolicy.builder().mode(null)).isInstanceOf(EasyRedisConfigurationException.class);
	}

	@Test
	void bigKeyPolicyCarriesConfiguredValues() {
		BigKeyPolicy policy = BigKeyPolicy.builder()
			.mode(BigKeyMode.REJECT)
			.stringThresholdBytes(1024)
			.collectionElementThreshold(100)
			.build();
		assertThat(policy.getMode()).isEqualTo(BigKeyMode.REJECT);
		assertThat(policy.getStringThresholdBytes()).isEqualTo(1024);
		assertThat(policy.getCollectionElementThreshold()).isEqualTo(100);
	}

}

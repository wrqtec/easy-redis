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
package io.github.easyredis.core.ops;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for the {@link KeyTtl} result type: the three TTL states must stay
 * distinguishable and an expiring TTL must be a positive duration.
 *
 * @author Easy Redis contributors
 */
class KeyTtlTests {

	@Test
	void missingAndPersistentAreSharedDistinguishableStates() {
		assertThat(KeyTtl.missing().isMissing()).isTrue();
		assertThat(KeyTtl.missing()).isSameAs(KeyTtl.missing());
		assertThat(KeyTtl.missing().getState()).isEqualTo(KeyTtl.State.MISSING);
		assertThat(KeyTtl.missing().getTtl()).isNull();

		assertThat(KeyTtl.persistent().isPersistent()).isTrue();
		assertThat(KeyTtl.persistent()).isSameAs(KeyTtl.persistent());
		assertThat(KeyTtl.persistent().getState()).isEqualTo(KeyTtl.State.PERSISTENT);
		assertThat(KeyTtl.persistent().getTtl()).isNull();

		assertThat(KeyTtl.missing()).isNotEqualTo(KeyTtl.persistent());
	}

	@Test
	void expiringCarriesTheRemainingTtl() {
		KeyTtl ttl = KeyTtl.expiring(Duration.ofSeconds(5));
		assertThat(ttl.isExpiring()).isTrue();
		assertThat(ttl.getState()).isEqualTo(KeyTtl.State.EXPIRING);
		assertThat(ttl.getTtl()).isEqualTo(Duration.ofSeconds(5));
	}

	@Test
	void expiringRejectsNonPositiveTtls() {
		assertThatThrownBy(() -> KeyTtl.expiring(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> KeyTtl.expiring(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> KeyTtl.expiring(Duration.ofSeconds(-1))).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void equalityFollowsStateAndTtl() {
		assertThat(KeyTtl.expiring(Duration.ofSeconds(5))).isEqualTo(KeyTtl.expiring(Duration.ofSeconds(5)));
		assertThat(KeyTtl.expiring(Duration.ofSeconds(5))).isNotEqualTo(KeyTtl.expiring(Duration.ofSeconds(6)));
		assertThat(KeyTtl.expiring(Duration.ofSeconds(5)).hashCode())
			.isEqualTo(KeyTtl.expiring(Duration.ofSeconds(5)).hashCode());
	}

}

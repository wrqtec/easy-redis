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
package io.github.easyredis.core.spi;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link InstanceSpi} singleton resolution (ER-102): instance-specific
 * wins, global fallback, ambiguity fails fast, built-in default is never suppressed by
 * another instance's extension.
 */
class InstanceSpiTests {

	@Test
	void instanceSpecificWinsOverGlobal() {
		String resolved = InstanceSpi.resolveSingleton(String.class, "orders", Collections.singletonList("global"),
				Collections.singletonList("specific"), "builtin");
		assertThat(resolved).isEqualTo("specific");
	}

	@Test
	void globalIsFallbackWhenNoSpecific() {
		String resolved = InstanceSpi.resolveSingleton(String.class, "orders", Collections.singletonList("global"),
				Collections.<String>emptyList(), "builtin");
		assertThat(resolved).isEqualTo("global");
	}

	@Test
	void builtInDefaultWhenNoCandidates() {
		String resolved = InstanceSpi.resolveSingleton(String.class, "orders", Collections.<String>emptyList(),
				Collections.<String>emptyList(), "builtin");
		assertThat(resolved).isEqualTo("builtin");
	}

	@Test
	void optionalSpiResolvesToNullWithoutDefault() {
		assertThat(InstanceSpi.resolveSingleton(String.class, "orders", null, null, null)).isNull();
	}

	@Test
	void multipleCandidatesAtWinningLayerFail() {
		assertThatThrownBy(() -> InstanceSpi.resolveSingleton(String.class, "orders",
				Collections.singletonList("global"), Arrays.asList("a", "b"), "builtin"))
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_AMBIGUOUS_SPI))
			.hasMessageContaining("instance-specific");
		assertThatThrownBy(() -> InstanceSpi.resolveSingleton(String.class, "orders", Arrays.asList("a", "b"),
				Collections.<String>emptyList(), "builtin"))
			.isInstanceOf(EasyRedisConfigurationException.class);
	}

	@Test
	void collectionSpiGathersBothLayers() {
		List<String> all = InstanceSpi.collectAll(Arrays.asList("g1", "g2"), Collections.singletonList("s1"));
		assertThat(all).containsExactly("g1", "g2", "s1");
		assertThatThrownBy(() -> all.add("x")).isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void forInstanceFiltersByName() {
		assertThat(
				InstanceSpi.forInstance(Collections.singletonMap("orders", Collections.singletonList("s1")), "orders"))
			.containsExactly("s1");
		assertThat(InstanceSpi.forInstance(Collections.singletonMap("orders", Collections.singletonList("s1")),
				"payments"))
			.isEmpty();
		assertThat(InstanceSpi.forInstance(null, "orders")).isEmpty();
	}

}

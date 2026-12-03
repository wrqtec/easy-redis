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
package io.github.easyredis.cache;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CacheSettingsTests {

	@Test
	void defaultsAndNullResultSemanticsAreExplicit() {
		CacheSettings settings = CacheSettings.defaults();
		assertThat(settings.getRemoteTtl()).isEqualTo(Duration.ofSeconds(60));
		assertThat(settings.getLocalRefreshAfter()).isLessThan(settings.getLocalTtl());
		assertThat(CacheLoadResult.nullValue().isFound()).isTrue();
		assertThat(CacheLoadResult.nullValue().isNullValue()).isTrue();
		assertThat(CacheLoadResult.notFound().isFound()).isFalse();
		assertThat(CacheGetResult.miss().getSource()).isEqualTo(CacheSource.NONE);
	}

	@Test
	void jitterStaysWithinConfiguredTtlRange() {
		Duration base = Duration.ofSeconds(10);
		Duration extra = Duration.ofMillis(100);
		for (int index = 0; index < 100; index++) {
			Duration ttl = MultiLevelCacheImpl.jittered(base, extra);
			assertThat(ttl).isBetween(base, base.plus(extra));
		}
		assertThat(MultiLevelCacheImpl.jittered(base, Duration.ZERO)).isEqualTo(base);
	}

	@Test
	void invalidSettingsAndOptionsFailFast() {
		assertThatThrownBy(() -> CacheSettings.builder().remoteTtl(Duration.ZERO).build())
			.isInstanceOf(CacheUsageException.class);
		assertThatThrownBy(() -> CacheSettings.builder()
			.localTtl(Duration.ofMillis(1))
			.localRefreshAfter(Duration.ofMillis(2))
			.build()).isInstanceOf(CacheUsageException.class);
		assertThatThrownBy(
				() -> CacheSettings.builder().remoteTtl(Duration.ofMillis(1)).ttlJitter(Duration.ofMillis(2)).build())
			.isInstanceOf(CacheUsageException.class);
		assertThatThrownBy(() -> CacheGetOptions.builder().minimumVersion(-1)).isInstanceOf(CacheUsageException.class);
		assertThatThrownBy(() -> CacheValue.of(0, "value")).isInstanceOf(CacheUsageException.class);
	}

}

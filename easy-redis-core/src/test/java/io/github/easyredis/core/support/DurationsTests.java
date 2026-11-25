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
package io.github.easyredis.core.support;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link Durations} annotated duration strings (ER-101).
 */
class DurationsTests {

	@Test
	void parsesUnitSuffixedValues() {
		assertThat(Durations.parse("250ms")).isEqualTo(Duration.ofMillis(250));
		assertThat(Durations.parse("2s")).isEqualTo(Duration.ofSeconds(2));
		assertThat(Durations.parse("30s")).isEqualTo(Duration.ofSeconds(30));
		assertThat(Durations.parse("5m")).isEqualTo(Duration.ofMinutes(5));
		assertThat(Durations.parse("1h")).isEqualTo(Duration.ofHours(1));
		assertThat(Durations.parse("2d")).isEqualTo(Duration.ofDays(2));
		assertThat(Durations.parse("1.5s")).isEqualTo(Duration.ofMillis(1500));
	}

	@Test
	void bareNumberMeansMilliseconds() {
		assertThat(Durations.parse("500")).isEqualTo(Duration.ofMillis(500));
	}

	@Test
	void parsesIso8601() {
		assertThat(Durations.parse("PT2S")).isEqualTo(Duration.ofSeconds(2));
	}

	@Test
	void rejectsGarbageWithStableCode() {
		assertThatThrownBy(() -> Durations.parse("soon")).isInstanceOfSatisfying(EasyRedisConfigurationException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_DURATION));
		assertThatThrownBy(() -> Durations.parse("")).isInstanceOf(EasyRedisConfigurationException.class);
		assertThatThrownBy(() -> Durations.parse("10x")).isInstanceOf(EasyRedisConfigurationException.class);
	}

	@Test
	void formatsNaturally() {
		assertThat(Durations.format(Duration.ofSeconds(2))).isEqualTo("2s");
		assertThat(Durations.format(Duration.ofMillis(250))).isEqualTo("250ms");
		assertThat(Durations.format(Duration.ofMinutes(30))).isEqualTo("30m");
		assertThat(Durations.format(Duration.ofDays(1))).isEqualTo("1d");
	}

}

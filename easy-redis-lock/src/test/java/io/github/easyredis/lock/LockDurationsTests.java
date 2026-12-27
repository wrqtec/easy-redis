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
package io.github.easyredis.lock;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * Tests for the annotation duration text format ({@link LockDurations}) used by
 * {@link EasyLock#waitTime()} and {@link EasyLock#leaseTime()} (ER-204).
 *
 * @author Easy Redis contributors
 */
class LockDurationsTests {

	@Test
	void parsesUnitSuffixedValues() {
		assertThat(LockDurations.parse("500ms", "waitTime")).isEqualTo(Duration.ofMillis(500));
		assertThat(LockDurations.parse("3s", "waitTime")).isEqualTo(Duration.ofSeconds(3));
		assertThat(LockDurations.parse("1m", "leaseTime")).isEqualTo(Duration.ofMinutes(1));
		assertThat(LockDurations.parse("2h", "leaseTime")).isEqualTo(Duration.ofHours(2));
		assertThat(LockDurations.parse(" 500MS ", "waitTime")).isEqualTo(Duration.ofMillis(500));
		assertThat(LockDurations.parse("10S", "waitTime")).isEqualTo(Duration.ofSeconds(10));
	}

	@Test
	void parsesIso8601Values() {
		assertThat(LockDurations.parse("PT3S", "waitTime")).isEqualTo(Duration.ofSeconds(3));
		assertThat(LockDurations.parse("PT0.5S", "waitTime")).isEqualTo(Duration.ofMillis(500));
	}

	@Test
	void rejectsBareNumbersAndMalformedText() {
		assertThatIllegalArgumentException().isThrownBy(() -> LockDurations.parse("3000", "waitTime"))
			.withMessageContaining("waitTime")
			.withMessageContaining("3000");
		assertThatIllegalArgumentException().isThrownBy(() -> LockDurations.parse("abc", "waitTime"))
			.withMessageContaining("not a valid duration");
		assertThatIllegalArgumentException().isThrownBy(() -> LockDurations.parse("ms", "waitTime"));
		assertThatIllegalArgumentException().isThrownBy(() -> LockDurations.parse("", "waitTime"));
		assertThatIllegalArgumentException().isThrownBy(() -> LockDurations.parse(null, "waitTime"))
			.withMessageContaining("must not be null");
	}

	@Test
	void rejectsNegativeAndOverflowingValues() {
		assertThatIllegalArgumentException().isThrownBy(() -> LockDurations.parse("-PT3S", "waitTime"))
			.withMessageContaining("must not be negative");
		assertThatIllegalArgumentException().isThrownBy(() -> LockDurations.parse("-1s", "waitTime"))
			.withMessageContaining("out of range");
		assertThatIllegalArgumentException().isThrownBy(() -> LockDurations.parse(Long.MAX_VALUE + "h", "leaseTime"))
			.withMessageContaining("out of range");
	}

}

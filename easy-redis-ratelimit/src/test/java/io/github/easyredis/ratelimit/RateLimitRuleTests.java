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
package io.github.easyredis.ratelimit;

import java.lang.reflect.Method;
import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Public API, annotation defaults, duration and exact-arithmetic boundary tests. */
class RateLimitRuleTests {

	@Test
	void annotationDeclaresRequiredCapacityAndSafeDefaults() throws Exception {
		Method method = Sample.class.getDeclaredMethod("limited", String.class);
		RateLimiter annotation = method.getAnnotation(RateLimiter.class);
		assertThat(annotation.algorithm()).isEqualTo(RateLimitAlgorithm.TOKEN_BUCKET);
		assertThat(annotation.failurePolicy()).isEqualTo(RateLimitFailurePolicy.FAIL_CLOSED);
		assertThat(annotation.capacity()).isEqualTo(20);
		assertThat(annotation.rate()).isEqualTo(10);
		assertThat(annotation.per()).isEqualTo("1s");
		assertThat(annotation.cost()).isEqualTo(1);
		assertThat(annotation.generation()).isEqualTo("0");
	}

	@Test
	void invalidArithmeticAndCostFailFast() {
		assertThatThrownBy(() -> RateLimitRule.tokenBucket(1, 1, Duration.ofSeconds(1)).withCost(2))
			.isInstanceOf(RateLimitUsageException.class);
		assertThatThrownBy(() -> RateLimitRule.tokenBucket(RateLimitMath.MAX_EXACT, 1, Duration.ofSeconds(1)))
			.isInstanceOf(RateLimitUsageException.class);
		assertThatThrownBy(() -> RateLimitRule.tokenBucket(1, 1, Duration.ofNanos(1)))
			.isInstanceOf(RateLimitUsageException.class);
		assertThatThrownBy(() -> RateLimitRule.tokenBucket(1, RateLimitMath.MAX_EXACT, Duration.ofDays(1000)))
			.isInstanceOf(RateLimitUsageException.class);
	}

	@Test
	void exactModelMatchesIntegerReferenceAtFractionalAndLongBoundaries() {
		RateLimitRule rule = RateLimitRule.tokenBucket(20, 7, Duration.ofSeconds(3));
		long remaining = 0L;
		long remainder = 0L;
		long actual = RateLimitMath.timeUntil(3 * RateLimitMath.SCALE, remaining, remainder, rule.rateUnits(),
				rule.periodMicros());
		long expected = (long) Math
			.ceil((3 * RateLimitMath.SCALE * (double) rule.periodMicros() - remainder) / rule.rateUnits());
		assertThat(actual).isEqualTo(expected).isEqualTo(1_285_715L);
		assertThat(RateLimitMath.durationOfMicros(actual)).isEqualTo(Duration.ofNanos(1_285_715_000L));
	}

	@Test
	void durationParserRejectsAmbiguousAndMalformedValues() {
		assertThat(RateLimitDurations.parse("250ms", "per")).isEqualTo(Duration.ofMillis(250));
		assertThat(RateLimitDurations.parse("PT2S", "per")).isEqualTo(Duration.ofSeconds(2));
		assertThatThrownBy(() -> RateLimitDurations.parse("10", "per")).isInstanceOf(RateLimitUsageException.class);
		assertThatThrownBy(() -> RateLimitDurations.parse("-1s", "per")).isInstanceOf(RateLimitUsageException.class);
	}

	static class Sample {

		@RateLimiter(key = "#id", capacity = 20, rate = 10)
		public void limited(String id) {
		}

	}

}

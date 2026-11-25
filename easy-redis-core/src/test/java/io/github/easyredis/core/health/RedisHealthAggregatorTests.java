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
package io.github.easyredis.core.health;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * Tests for {@link RedisHealthAggregator}: the full critical/non-critical status matrix.
 *
 * @author Easy Redis contributors
 */
class RedisHealthAggregatorTests {

	@Test
	void emptyMapAggregatesToUnknown() {
		assertThat(RedisHealthAggregator.aggregate(Collections.<String, RedisHealth>emptyMap(), null))
			.isEqualTo(RedisHealthStatus.UNKNOWN);
	}

	@Test
	void nullMapIsRejected() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> RedisHealthAggregator.aggregate(null, Collections.<String>emptySet()));
	}

	@Test
	void allUpAggregatesToUp() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("primary", RedisHealth.up());
		health.put("cache", RedisHealth.up());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.UP);
	}

	@Test
	void criticalDownAggregatesToDown() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("primary", RedisHealth.down());
		health.put("cache", RedisHealth.up());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.DOWN);
	}

	@Test
	void criticalUnknownAggregatesToDown() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("primary", RedisHealth.unknown());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.DOWN);
	}

	@Test
	void missingCriticalInstanceCountsAsUnknownAndAggregatesToDown() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("cache", RedisHealth.up());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.DOWN);
	}

	@Test
	void criticalDegradedAggregatesToDegraded() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("primary", RedisHealth.degraded());
		health.put("cache", RedisHealth.up());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.DEGRADED);
	}

	@Test
	void nonCriticalDownAggregatesToDegradedNotDown() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("primary", RedisHealth.up());
		health.put("cache", RedisHealth.down());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.DEGRADED);
	}

	@Test
	void nonCriticalUnknownAggregatesToDegraded() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("primary", RedisHealth.up());
		health.put("cache", RedisHealth.unknown());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.DEGRADED);
	}

	@Test
	void nonCriticalDegradedAggregatesToDegraded() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("cache", RedisHealth.degraded());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.<String>emptySet()))
			.isEqualTo(RedisHealthStatus.DEGRADED);
	}

	@Test
	void criticalFailureWinsOverNonCriticalIssues() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("primary", RedisHealth.down());
		health.put("cache", RedisHealth.degraded());
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.DOWN);
	}

	@Test
	void nullHealthEntryCountsAsUnknown() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("primary", RedisHealth.up());
		health.put("cache", null);
		assertThat(RedisHealthAggregator.aggregate(health, Collections.singleton("primary")))
			.isEqualTo(RedisHealthStatus.DEGRADED);
	}

	@Test
	void noCriticalSetAggregatesWithoutCriticalRules() {
		Map<String, RedisHealth> health = new LinkedHashMap<>();
		health.put("a", RedisHealth.up());
		health.put("b", RedisHealth.up());
		assertThat(RedisHealthAggregator.aggregate(health, null)).isEqualTo(RedisHealthStatus.UP);
	}

}

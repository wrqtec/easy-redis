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
package io.github.easyredis.monitor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.hotkey.HotKeyView;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerClientMetricsSourceTests {

	@Test
	void readsOnlyTheSelectedInstanceAndAllowListedTags() {
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		Timer timer = Timer.builder("easyredis.command.duration")
			.tags("instance", "orders", "command", "string.get", "outcome", "success")
			.register(registry);
		timer.record(20, TimeUnit.MILLISECONDS);
		Counter.builder("easyredis.command.slow")
			.tags("instance", "orders", "command", "string.get")
			.register(registry)
			.increment(2);
		Gauge.builder("easyredis.pool.active", () -> 3).tags("instance", "orders").register(registry);
		Counter.builder("easyredis.command.slow").tags("instance", "other").register(registry).increment();
		Counter.builder("other.counter").tags("instance", "orders").register(registry).increment();
		Counter.builder("easyredis.unsafe").tags("instance", "orders", "key", "secret").register(registry).increment();
		Instant now = Instant.parse("2026-12-09T10:00:00Z");
		MicrometerClientMetricsSource source = new MicrometerClientMetricsSource(registry, "orders",
				HotKeyView.disabled(), Clock.fixed(now, ZoneOffset.UTC));

		ClientMetricReading reading = source.read();

		assertThat(reading.getCapturedAt()).isEqualTo(now);
		assertThat(reading.getSamples()).hasSize(3);
		assertThat(reading.getSamples()).noneMatch(sample -> sample.getTags().containsKey("key"));
		ClientMetricSample timerSample = reading.getSamples()
			.stream()
			.filter(sample -> sample.getName().equals("easyredis.command.duration"))
			.findFirst()
			.orElseThrow(AssertionError::new);
		assertThat(timerSample.getCount()).isEqualTo(1);
		assertThat(timerSample.getTotalTime()).isEqualTo(0.02);
		assertThat(reading.getHotKeys().getTopKeys()).isEmpty();
	}

}

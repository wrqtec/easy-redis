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

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.hotkey.HotKeyView;

import static org.assertj.core.api.Assertions.assertThat;

class LocalTrendStoreTests {

	@Test
	void computesCounterAndTimerDeltasAndMarksResets() {
		LocalTrendStore store = new LocalTrendStore(Duration.ofMinutes(30), 4, 20);
		Instant first = Instant.parse("2026-12-09T10:00:00Z");
		store.record("orders", reading(first, counter(10), timer(5, 1)));
		store.record("orders", reading(first.plusSeconds(5), counter(15), timer(8, 2.5)));
		store.record("orders", reading(first.plusSeconds(10), counter(2), timer(1, 0.1)));

		ClientTrendSnapshot snapshot = store.snapshot("orders");
		ClientTrendPoint counter = snapshot.getSeries()
			.stream()
			.filter(series -> series.getName().equals("easyredis.command.slow"))
			.findFirst()
			.orElseThrow(AssertionError::new)
			.getPoints()
			.get(2);
		assertThat(counter.getDelta()).isEqualTo(2);
		assertThat(counter.isReset()).isTrue();
		ClientTrendPoint timer = snapshot.getSeries()
			.stream()
			.filter(series -> series.getName().equals("easyredis.command.duration"))
			.findFirst()
			.orElseThrow(AssertionError::new)
			.getPoints()
			.get(1);
		assertThat(timer.getDeltaCount()).isEqualTo(3);
		assertThat(timer.getDeltaTotalTime()).isEqualTo(1.5);
	}

	@Test
	void enforcesGlobalSeriesAndPointCapsAndRetention() {
		LocalTrendStore store = new LocalTrendStore(Duration.ofSeconds(10), 2, 3);
		Instant now = Instant.parse("2026-12-09T10:00:00Z");
		store.record("orders", reading(now, counter(1), timer(1, 0.1)));
		store.record("other", reading(now.plusSeconds(1), counter(1)));
		store.record("orders", reading(now.plusSeconds(2), counter(2), timer(2, 0.2)));
		assertThat(store.pointCount()).isEqualTo(3);
		store.record("orders", reading(now.plusSeconds(20), counter(3), timer(3, 0.3)));

		assertThat(store.seriesCount()).isEqualTo(2);
		assertThat(store.pointCount()).isEqualTo(2);
		assertThat(store.snapshot("other").getDroppedSamples()).isEqualTo(1);
		for (ClientTrendSeries series : store.snapshot("orders").getSeries()) {
			assertThat(series.getPoints()).allMatch(point -> !point.getTimestamp().isBefore(now.plusSeconds(10)));
		}
	}

	private static ClientMetricReading reading(Instant timestamp, ClientMetricSample... samples) {
		return new ClientMetricReading(timestamp, java.util.Arrays.asList(samples), HotKeyView.disabled().snapshot());
	}

	private static ClientMetricSample counter(double value) {
		return new ClientMetricSample("easyredis.command.slow", Collections.singletonMap("instance", "orders"),
				ClientMetricSample.Kind.COUNTER, value, 0, 0, 0);
	}

	private static ClientMetricSample timer(long count, double totalTime) {
		return new ClientMetricSample("easyredis.command.duration", Collections.singletonMap("instance", "orders"),
				ClientMetricSample.Kind.TIMER, Double.NaN, count, totalTime, totalTime);
	}

}

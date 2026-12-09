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
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ClientMetricsMonitorTests {

	@Test
	void collectsCurrentMetricsAndBoundedSingleInstanceTrends() {
		ClientMetricsSettings settings = ClientMetricsSettings.builder()
			.collection(MonitorCollectionSettings.builder().interval(Duration.ofMillis(50)).critical(true).build())
			.retention(Duration.ofMinutes(30))
			.maxSeries(8)
			.maxPoints(32)
			.build();
		ClientMetricsMonitor monitor = ClientMetricsMonitor.create(settings);
		try {
			monitor.register(new ClientMetricsSource() {
				@Override
				public String getInstanceName() {
					return "orders";
				}

				@Override
				public ClientMetricReading read() {
					ClientMetricSample sample = new ClientMetricSample("easyredis.command.slow",
							Collections.singletonMap("instance", "orders"), ClientMetricSample.Kind.COUNTER, 2, 0, 0,
							0);
					return new ClientMetricReading(Instant.now(), Collections.singletonList(sample),
							HotKeyView.disabled().snapshot());
				}
			});
			monitor.start();

			ClientMetricsSnapshot snapshot = monitor.snapshot("orders");
			assertThat(snapshot.getStatus()).isEqualTo(ClientMetricsSnapshot.Status.UP);
			assertThat(snapshot.getScope()).isEqualTo("PROCESS_INSTANCE");
			assertThat(snapshot.getCatalogVersion()).isEqualTo("5");
			assertThat(snapshot.getSamples()).hasSize(1);
			assertThat(monitor.trends("orders").getSeries().get(0).getPoints()).isNotEmpty();
			assertThat(monitor.snapshot("missing")).isNull();
			assertThat(monitor.trends("missing")).isNull();
		}
		finally {
			monitor.close();
		}
	}

	@Test
	void closeStopsTheSharedClientScheduler() {
		ClientMetricsMonitor monitor = ClientMetricsMonitor.create(ClientMetricsSettings.builder().build());
		monitor.start();
		monitor.close();

		long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
		while (hasClientScheduler() && System.nanoTime() < deadline) {
			try {
				Thread.sleep(10);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
		assertThat(hasClientScheduler()).isFalse();
	}

	private static boolean hasClientScheduler() {
		return Thread.getAllStackTraces()
			.keySet()
			.stream()
			.anyMatch(thread -> thread.isAlive() && thread.getName().equals("easy-redis-monitor-client"));
	}

	@Test
	void rejectsUnboundedOrInconsistentSettings() {
		assertThat(ClientMetricsSettings.builder().build().getRetention()).isEqualTo(Duration.ofMinutes(30));
		assertThat(ClientMetricsSettings.builder().build().getCollection().getInterval())
			.isEqualTo(Duration.ofSeconds(5));
		assertThatIllegalArgumentException().isThrownBy(() -> ClientMetricsSettings.builder().maxSeries(0).build());
		assertThatIllegalArgumentException()
			.isThrownBy(() -> ClientMetricsSettings.builder().maxSeries(4).maxPoints(3).build());
		assertThatIllegalArgumentException()
			.isThrownBy(() -> ClientMetricsSettings.builder().retention(Duration.ofSeconds(1)).build());
	}

}

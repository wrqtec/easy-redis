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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class LocalTrendStore {

	private final Duration retention;

	private final int maxSeries;

	private final int maxPoints;

	private final Map<SeriesKey, SeriesState> states = new LinkedHashMap<>();

	private final ArrayDeque<PointReference> allPoints = new ArrayDeque<>();

	private final Map<String, Long> droppedSamples = new HashMap<>();

	LocalTrendStore(Duration retention, int maxSeries, int maxPoints) {
		this.retention = retention;
		this.maxSeries = maxSeries;
		this.maxPoints = maxPoints;
	}

	synchronized void record(String instanceName, ClientMetricReading reading) {
		Instant cutoff = reading.getCapturedAt().minus(this.retention);
		while (!this.allPoints.isEmpty() && this.allPoints.peekFirst().point.getTimestamp().isBefore(cutoff)) {
			removeOldest();
		}
		for (ClientMetricSample sample : reading.getSamples()) {
			SeriesKey key = new SeriesKey(instanceName, sample);
			SeriesState state = this.states.get(key);
			if (state == null && this.states.size() >= this.maxSeries) {
				this.droppedSamples.merge(instanceName, 1L, Long::sum);
				continue;
			}
			if (state == null) {
				state = new SeriesState(sample.getKind());
				this.states.put(key, state);
			}
			ClientTrendPoint point = point(reading.getCapturedAt(), sample, state.previous);
			state.previous = sample;
			state.points.addLast(point);
			this.allPoints.addLast(new PointReference(key, point));
			while (this.allPoints.size() > this.maxPoints) {
				removeOldest();
			}
		}
	}

	synchronized ClientTrendSnapshot snapshot(String instanceName) {
		List<ClientTrendSeries> result = new ArrayList<>();
		for (Map.Entry<SeriesKey, SeriesState> entry : this.states.entrySet()) {
			if (entry.getKey().instanceName.equals(instanceName)) {
				result.add(new ClientTrendSeries(entry.getKey().name, entry.getKey().tags, entry.getValue().kind,
						new ArrayList<>(entry.getValue().points)));
			}
		}
		return new ClientTrendSnapshot(instanceName, result, this.droppedSamples.getOrDefault(instanceName, 0L));
	}

	synchronized int seriesCount() {
		return this.states.size();
	}

	synchronized int pointCount() {
		return this.allPoints.size();
	}

	private void removeOldest() {
		PointReference reference = this.allPoints.pollFirst();
		if (reference != null) {
			SeriesState state = this.states.get(reference.key);
			if (state != null) {
				state.points.pollFirst();
			}
		}
	}

	private static ClientTrendPoint point(Instant timestamp, ClientMetricSample current, ClientMetricSample previous) {
		double delta = 0;
		long deltaCount = 0;
		double deltaTotalTime = 0;
		boolean reset = false;
		if (previous != null) {
			switch (current.getKind()) {
				case COUNTER:
					reset = current.getValue() < previous.getValue();
					delta = reset ? current.getValue() : current.getValue() - previous.getValue();
					break;
				case TIMER:
					reset = current.getCount() < previous.getCount()
							|| current.getTotalTime() < previous.getTotalTime();
					deltaCount = reset ? current.getCount() : current.getCount() - previous.getCount();
					deltaTotalTime = reset ? current.getTotalTime() : current.getTotalTime() - previous.getTotalTime();
					break;
				case GAUGE:
					delta = current.getValue() - previous.getValue();
					break;
				default:
					break;
			}
		}
		return new ClientTrendPoint(timestamp, current.getValue(), delta, current.getCount(), deltaCount,
				current.getTotalTime(), deltaTotalTime, reset);
	}

	private static final class SeriesKey {

		private final String instanceName;

		private final String name;

		private final Map<String, String> tags;

		SeriesKey(String instanceName, ClientMetricSample sample) {
			this.instanceName = instanceName;
			this.name = sample.getName();
			this.tags = sample.getTags();
		}

		@Override
		public boolean equals(Object other) {
			if (!(other instanceof SeriesKey)) {
				return false;
			}
			SeriesKey that = (SeriesKey) other;
			return this.instanceName.equals(that.instanceName) && this.name.equals(that.name)
					&& this.tags.equals(that.tags);
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.instanceName, this.name, this.tags);
		}

	}

	private static final class SeriesState {

		private final ClientMetricSample.Kind kind;

		private final ArrayDeque<ClientTrendPoint> points = new ArrayDeque<>();

		private ClientMetricSample previous;

		SeriesState(ClientMetricSample.Kind kind) {
			this.kind = kind;
		}

	}

	private static final class PointReference {

		private final SeriesKey key;

		private final ClientTrendPoint point;

		PointReference(SeriesKey key, ClientTrendPoint point) {
			this.key = key;
			this.point = point;
		}

	}

}

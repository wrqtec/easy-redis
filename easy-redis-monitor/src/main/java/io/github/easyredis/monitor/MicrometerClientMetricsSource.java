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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;

import io.github.easyredis.core.hotkey.HotKeyView;

/** Reads only EasyRedis meters belonging to one explicitly supplied logical instance. */
public final class MicrometerClientMetricsSource implements ClientMetricsSource {

	private static final Set<String> ALLOWED_TAGS = new HashSet<>(
			Arrays.asList("instance", "command", "outcome", "resource"));

	private final MeterRegistry registry;

	private final String instanceName;

	private final HotKeyView hotKeys;

	private final Clock clock;

	public MicrometerClientMetricsSource(MeterRegistry registry, String instanceName, HotKeyView hotKeys) {
		this(registry, instanceName, hotKeys, Clock.systemUTC());
	}

	MicrometerClientMetricsSource(MeterRegistry registry, String instanceName, HotKeyView hotKeys, Clock clock) {
		this.registry = Objects.requireNonNull(registry, "registry must not be null");
		this.instanceName = Objects.requireNonNull(instanceName, "instanceName must not be null");
		this.hotKeys = Objects.requireNonNull(hotKeys, "hotKeys must not be null");
		this.clock = Objects.requireNonNull(clock, "clock must not be null");
	}

	@Override
	public String getInstanceName() {
		return this.instanceName;
	}

	@Override
	public ClientMetricReading read() {
		List<ClientMetricSample> samples = new ArrayList<>();
		for (Meter meter : this.registry.getMeters()) {
			ClientMetricSample sample = sample(meter);
			if (sample != null) {
				samples.add(sample);
			}
		}
		samples.sort(
				Comparator.comparing(ClientMetricSample::getName).thenComparing(sample -> sample.getTags().toString()));
		return new ClientMetricReading(this.clock.instant(), samples, this.hotKeys.snapshot());
	}

	private ClientMetricSample sample(Meter meter) {
		Meter.Id id = meter.getId();
		if (!id.getName().startsWith("easyredis.") || !this.instanceName.equals(id.getTag("instance"))) {
			return null;
		}
		Map<String, String> tags = new TreeMap<>();
		for (Tag tag : id.getTags()) {
			if (!ALLOWED_TAGS.contains(tag.getKey())) {
				return null;
			}
			tags.put(tag.getKey(), tag.getValue());
		}
		if (meter instanceof Timer) {
			Timer timer = (Timer) meter;
			return finite(new ClientMetricSample(id.getName(), tags, ClientMetricSample.Kind.TIMER, Double.NaN,
					timer.count(), timer.totalTime(TimeUnit.SECONDS), timer.max(TimeUnit.SECONDS)));
		}
		if (meter instanceof Counter) {
			return finite(new ClientMetricSample(id.getName(), tags, ClientMetricSample.Kind.COUNTER,
					((Counter) meter).count(), 0, 0, 0));
		}
		if (meter instanceof Gauge) {
			return finite(new ClientMetricSample(id.getName(), tags, ClientMetricSample.Kind.GAUGE,
					((Gauge) meter).value(), 0, 0, 0));
		}
		return null;
	}

	private static ClientMetricSample finite(ClientMetricSample sample) {
		if (!Double.isFinite(sample.getValue()) && sample.getKind() != ClientMetricSample.Kind.TIMER) {
			return null;
		}
		if (!Double.isFinite(sample.getTotalTime()) || !Double.isFinite(sample.getMax())) {
			return null;
		}
		return sample;
	}

}

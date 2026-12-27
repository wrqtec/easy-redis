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

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/** One allow-listed client metric sample. Timer durations use seconds. */
public final class ClientMetricSample {

	public enum Kind {

		COUNTER, GAUGE, TIMER

	}

	private final String name;

	private final Map<String, String> tags;

	private final Kind kind;

	private final double value;

	private final long count;

	private final double totalTime;

	private final double max;

	public ClientMetricSample(String name, Map<String, String> tags, Kind kind, double value, long count,
			double totalTime, double max) {
		this.name = name;
		this.tags = Collections.unmodifiableMap(new TreeMap<>(tags));
		this.kind = kind;
		this.value = value;
		this.count = count;
		this.totalTime = totalTime;
		this.max = max;
	}

	public String getName() {
		return this.name;
	}

	public Map<String, String> getTags() {
		return this.tags;
	}

	public Kind getKind() {
		return this.kind;
	}

	public double getValue() {
		return this.value;
	}

	public long getCount() {
		return this.count;
	}

	public double getTotalTime() {
		return this.totalTime;
	}

	public double getMax() {
		return this.max;
	}

}

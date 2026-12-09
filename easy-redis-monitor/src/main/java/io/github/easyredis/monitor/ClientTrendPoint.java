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

import java.time.Instant;

/** One trend point; counter/timer deltas are local adjacent-sample differences. */
public final class ClientTrendPoint {

	private final Instant timestamp;

	private final double value;

	private final double delta;

	private final long count;

	private final long deltaCount;

	private final double totalTime;

	private final double deltaTotalTime;

	private final boolean reset;

	ClientTrendPoint(Instant timestamp, double value, double delta, long count, long deltaCount, double totalTime,
			double deltaTotalTime, boolean reset) {
		this.timestamp = timestamp;
		this.value = value;
		this.delta = delta;
		this.count = count;
		this.deltaCount = deltaCount;
		this.totalTime = totalTime;
		this.deltaTotalTime = deltaTotalTime;
		this.reset = reset;
	}

	public Instant getTimestamp() {
		return this.timestamp;
	}

	public double getValue() {
		return this.value;
	}

	public double getDelta() {
		return this.delta;
	}

	public long getCount() {
		return this.count;
	}

	public long getDeltaCount() {
		return this.deltaCount;
	}

	public double getTotalTime() {
		return this.totalTime;
	}

	public double getDeltaTotalTime() {
		return this.deltaTotalTime;
	}

	public boolean isReset() {
		return this.reset;
	}

}

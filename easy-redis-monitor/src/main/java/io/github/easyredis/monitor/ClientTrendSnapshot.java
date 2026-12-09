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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Bounded trend response for one process-local logical instance. */
public final class ClientTrendSnapshot {

	private final String instanceName;

	private final List<ClientTrendSeries> series;

	private final long droppedSamples;

	ClientTrendSnapshot(String instanceName, List<ClientTrendSeries> series, long droppedSamples) {
		this.instanceName = instanceName;
		this.series = Collections.unmodifiableList(new ArrayList<>(series));
		this.droppedSamples = droppedSamples;
	}

	public String getInstanceName() {
		return this.instanceName;
	}

	public List<ClientTrendSeries> getSeries() {
		return this.series;
	}

	public long getDroppedSamples() {
		return this.droppedSamples;
	}

	public String getScope() {
		return "PROCESS_INSTANCE";
	}

}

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
import java.util.Collections;
import java.util.List;

import io.github.easyredis.core.hotkey.HotKeySnapshot;
import io.github.easyredis.core.metrics.EasyRedisMeters;

/** Current process-local, single-instance client metrics and hot-key view. */
public final class ClientMetricsSnapshot {

	public enum Status {

		EMPTY, UP, STALE

	}

	private final String instanceName;

	private final Status status;

	private final Instant capturedAt;

	private final String errorType;

	private final List<ClientMetricSample> samples;

	private final HotKeySnapshot hotKeys;

	private ClientMetricsSnapshot(String instanceName, Status status, ClientMetricReading reading, String errorType) {
		this.instanceName = instanceName;
		this.status = status;
		this.capturedAt = reading != null ? reading.getCapturedAt() : null;
		this.errorType = errorType;
		this.samples = reading != null ? reading.getSamples() : Collections.emptyList();
		this.hotKeys = reading != null ? reading.getHotKeys() : null;
	}

	static ClientMetricsSnapshot from(String name, CollectionSnapshot<ClientMetricReading> snapshot) {
		return new ClientMetricsSnapshot(name, Status.valueOf(snapshot.getStatus().name()), snapshot.getLastValue(),
				snapshot.getErrorType());
	}

	public String getInstanceName() {
		return this.instanceName;
	}

	public Status getStatus() {
		return this.status;
	}

	public Instant getCapturedAt() {
		return this.capturedAt;
	}

	public String getErrorType() {
		return this.errorType;
	}

	public List<ClientMetricSample> getSamples() {
		return this.samples;
	}

	public HotKeySnapshot getHotKeys() {
		return this.hotKeys;
	}

	public String getCatalogVersion() {
		return EasyRedisMeters.CATALOG_VERSION;
	}

	public String getScope() {
		return "PROCESS_INSTANCE";
	}

}

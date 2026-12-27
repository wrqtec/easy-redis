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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.easyredis.core.hotkey.HotKeySnapshot;

/** Immutable reading from one process-local logical client instance. */
public final class ClientMetricReading {

	private final Instant capturedAt;

	private final List<ClientMetricSample> samples;

	private final HotKeySnapshot hotKeys;

	public ClientMetricReading(Instant capturedAt, List<ClientMetricSample> samples, HotKeySnapshot hotKeys) {
		this.capturedAt = capturedAt;
		this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
		this.hotKeys = hotKeys;
	}

	public Instant getCapturedAt() {
		return this.capturedAt;
	}

	public List<ClientMetricSample> getSamples() {
		return this.samples;
	}

	public HotKeySnapshot getHotKeys() {
		return this.hotKeys;
	}

}

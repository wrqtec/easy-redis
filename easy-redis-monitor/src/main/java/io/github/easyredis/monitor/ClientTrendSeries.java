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
import java.util.Map;

/** One bounded local metric time series. */
public final class ClientTrendSeries {

	private final String name;

	private final Map<String, String> tags;

	private final ClientMetricSample.Kind kind;

	private final List<ClientTrendPoint> points;

	ClientTrendSeries(String name, Map<String, String> tags, ClientMetricSample.Kind kind,
			List<ClientTrendPoint> points) {
		this.name = name;
		this.tags = tags;
		this.kind = kind;
		this.points = Collections.unmodifiableList(new ArrayList<>(points));
	}

	public String getName() {
		return this.name;
	}

	public Map<String, String> getTags() {
		return this.tags;
	}

	public ClientMetricSample.Kind getKind() {
		return this.kind;
	}

	public List<ClientTrendPoint> getPoints() {
		return this.points;
	}

}

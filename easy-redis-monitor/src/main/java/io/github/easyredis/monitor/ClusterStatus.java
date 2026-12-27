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
import java.util.LinkedHashMap;
import java.util.Map;

/** Typed, allow-listed CLUSTER INFO values. */
public final class ClusterStatus {

	private final String state;

	private final Map<String, Long> numbers;

	ClusterStatus(String state, Map<String, Long> numbers) {
		this.state = state;
		this.numbers = Collections.unmodifiableMap(new LinkedHashMap<>(numbers));
	}

	public String getState() {
		return this.state;
	}

	public Map<String, Long> getNumbers() {
		return this.numbers;
	}

}

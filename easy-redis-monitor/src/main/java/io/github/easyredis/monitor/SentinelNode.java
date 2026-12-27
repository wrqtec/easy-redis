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

/** Sanitized Sentinel master, replica or peer description. */
public final class SentinelNode {

	private final String name;

	private final String host;

	private final int port;

	private final String flags;

	private final Map<String, Long> numbers;

	SentinelNode(String name, String host, int port, String flags, Map<String, Long> numbers) {
		this.name = name;
		this.host = host;
		this.port = port;
		this.flags = flags;
		this.numbers = Collections.unmodifiableMap(new LinkedHashMap<>(numbers));
	}

	public String getName() {
		return this.name;
	}

	public String getHost() {
		return this.host;
	}

	public int getPort() {
		return this.port;
	}

	public String getFlags() {
		return this.flags;
	}

	public Map<String, Long> getNumbers() {
		return this.numbers;
	}

}

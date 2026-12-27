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

/** Typed, allow-listed INFO values; raw INFO text is never retained. */
public final class ServerInfo {

	private final String redisVersion;

	private final String redisMode;

	private final String role;

	private final String masterLinkStatus;

	private final Map<String, Long> numbers;

	private final Map<String, Double> ratios;

	private final Map<Integer, KeyspaceInfo> keyspace;

	ServerInfo(String redisVersion, String redisMode, String role, String masterLinkStatus, Map<String, Long> numbers,
			Map<String, Double> ratios, Map<Integer, KeyspaceInfo> keyspace) {
		this.redisVersion = redisVersion;
		this.redisMode = redisMode;
		this.role = role;
		this.masterLinkStatus = masterLinkStatus;
		this.numbers = Collections.unmodifiableMap(new LinkedHashMap<>(numbers));
		this.ratios = Collections.unmodifiableMap(new LinkedHashMap<>(ratios));
		this.keyspace = Collections.unmodifiableMap(new LinkedHashMap<>(keyspace));
	}

	public String getRedisVersion() {
		return this.redisVersion;
	}

	public String getRedisMode() {
		return this.redisMode;
	}

	public String getRole() {
		return this.role;
	}

	public String getMasterLinkStatus() {
		return this.masterLinkStatus;
	}

	public Map<String, Long> getNumbers() {
		return this.numbers;
	}

	public Map<String, Double> getRatios() {
		return this.ratios;
	}

	public Map<Integer, KeyspaceInfo> getKeyspace() {
		return this.keyspace;
	}

	public static final class KeyspaceInfo {

		private final long keys;

		private final long expires;

		private final long averageTtl;

		KeyspaceInfo(long keys, long expires, long averageTtl) {
			this.keys = keys;
			this.expires = expires;
			this.averageTtl = averageTtl;
		}

		public long getKeys() {
			return this.keys;
		}

		public long getExpires() {
			return this.expires;
		}

		public long getAverageTtl() {
			return this.averageTtl;
		}

	}

}

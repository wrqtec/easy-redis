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

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

final class RedisInfoParser {

	private static final Set<String> NUMBERS = new HashSet<>(Arrays.asList("uptime_in_seconds", "connected_clients",
			"blocked_clients", "used_memory", "used_memory_rss", "maxmemory", "total_connections_received",
			"total_commands_processed", "instantaneous_ops_per_sec", "total_net_input_bytes", "total_net_output_bytes",
			"rejected_connections", "expired_keys", "evicted_keys", "keyspace_hits", "keyspace_misses",
			"connected_slaves", "master_sync_in_progress", "rdb_bgsave_in_progress", "aof_enabled",
			"aof_rewrite_in_progress", "cluster_enabled", "total_reads_processed", "total_writes_processed"));

	private static final int MAX_KEYSPACE_DATABASES = 128;

	ServerInfo parse(String info) {
		Map<String, Long> numbers = new LinkedHashMap<>();
		Map<String, Double> ratios = new LinkedHashMap<>();
		Map<Integer, ServerInfo.KeyspaceInfo> keyspace = new LinkedHashMap<>();
		Map<String, String> fields = new HashMap<>();
		if (info != null) {
			for (String line : info.split("\\R")) {
				if (line.isEmpty() || line.charAt(0) == '#') {
					continue;
				}
				int separator = line.indexOf(':');
				if (separator <= 0) {
					continue;
				}
				String name = line.substring(0, separator);
				String value = line.substring(separator + 1);
				if (NUMBERS.contains(name)) {
					parseLong(value).ifPresent(number -> numbers.put(name, number));
				}
				else if ("mem_fragmentation_ratio".equals(name)) {
					parseDouble(value).ifPresent(number -> ratios.put(name, number));
				}
				else if (name.startsWith("db") && keyspace.size() < MAX_KEYSPACE_DATABASES) {
					Map.Entry<Integer, ServerInfo.KeyspaceInfo> entry = parseKeyspace(name, value);
					if (entry != null) {
						keyspace.put(entry.getKey(), entry.getValue());
					}
				}
				else {
					fields.put(name, value);
				}
			}
		}
		return new ServerInfo(safeVersion(fields.get("redis_version")),
				enumValue(fields.get("redis_mode"), "standalone", "sentinel", "cluster"),
				enumValue(fields.get("role"), "master", "slave", "replica"),
				enumValue(fields.get("master_link_status"), "up", "down"), numbers, ratios, keyspace);
	}

	private static Map.Entry<Integer, ServerInfo.KeyspaceInfo> parseKeyspace(String name, String value) {
		final int database;
		try {
			database = Integer.parseInt(name.substring(2));
		}
		catch (NumberFormatException ex) {
			return null;
		}
		if (database < 0) {
			return null;
		}
		Map<String, Long> values = new HashMap<>();
		for (String item : value.split(",")) {
			int separator = item.indexOf('=');
			if (separator > 0) {
				parseLong(item.substring(separator + 1))
					.ifPresent(number -> values.put(item.substring(0, separator), number));
			}
		}
		Long keys = values.get("keys");
		if (keys == null) {
			return null;
		}
		return new java.util.AbstractMap.SimpleImmutableEntry<>(database, new ServerInfo.KeyspaceInfo(keys,
				values.getOrDefault("expires", 0L), values.getOrDefault("avg_ttl", 0L)));
	}

	private static java.util.OptionalLong parseLong(String value) {
		try {
			return java.util.OptionalLong.of(Long.parseLong(value));
		}
		catch (NumberFormatException ex) {
			return java.util.OptionalLong.empty();
		}
	}

	private static java.util.OptionalDouble parseDouble(String value) {
		try {
			double number = Double.parseDouble(value);
			return Double.isFinite(number) ? java.util.OptionalDouble.of(number) : java.util.OptionalDouble.empty();
		}
		catch (NumberFormatException ex) {
			return java.util.OptionalDouble.empty();
		}
	}

	private static String safeVersion(String value) {
		return value != null && value.length() <= 64 && value.matches("[0-9A-Za-z._-]+") ? value : "unknown";
	}

	private static String enumValue(String value, String... allowed) {
		if (value != null) {
			for (String candidate : allowed) {
				if (candidate.equals(value)) {
					return value;
				}
			}
		}
		return "unknown";
	}

}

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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class RedisSentinelParser {

	private static final Pattern SAFE = Pattern.compile("[a-zA-Z0-9_.:,\\-]{1,128}");

	private static final List<String> NUMBERS = Arrays.asList("port", "num-slaves", "num-other-sentinels", "quorum",
			"failover-timeout", "parallel-syncs", "down-after-milliseconds", "last-ping-sent", "last-ok-ping-reply",
			"last-ping-reply", "info-refresh", "role-reported-time", "config-epoch", "link-err-time",
			"link-pending-commands", "link-refcount");

	private RedisSentinelParser() {
	}

	static SentinelSnapshot snapshot(List<Map<String, String>> masters, Map<String, List<Map<String, String>>> replicas,
			Map<String, List<Map<String, String>>> sentinels) {
		List<SentinelNode> allReplicas = new ArrayList<>();
		List<SentinelNode> allSentinels = new ArrayList<>();
		for (Map<String, String> master : masters) {
			String name = master.get("name");
			for (Map<String, String> replica : replicas.getOrDefault(name, java.util.Collections.emptyList())) {
				allReplicas.add(node(replica, name));
			}
			for (Map<String, String> sentinel : sentinels.getOrDefault(name, java.util.Collections.emptyList())) {
				allSentinels.add(node(sentinel, name));
			}
		}
		List<SentinelNode> masterNodes = new ArrayList<>();
		for (Map<String, String> master : masters) {
			masterNodes.add(node(master, null));
		}
		return new SentinelSnapshot(masterNodes, allReplicas, allSentinels);
	}

	private static SentinelNode node(Map<String, String> values, String masterName) {
		Map<String, Long> numbers = new LinkedHashMap<>();
		for (String key : NUMBERS) {
			String value = values.get(key);
			if (value == null) {
				continue;
			}
			try {
				numbers.put(key, Long.parseLong(value));
			}
			catch (NumberFormatException ignored) {
				// Ignore malformed values.
			}
		}
		Long port = numbers.remove("port");
		String name = safe(
				masterName != null ? masterName + "/" + values.getOrDefault("name", "") : values.get("name"));
		String host = safe(values.get("ip"));
		String flags = safe(values.get("flags"));
		return new SentinelNode(name, host, port == null || port < 1 || port > 65535 ? 0 : port.intValue(), flags,
				numbers);
	}

	private static String safe(String value) {
		return value != null && SAFE.matcher(value).matches() ? value : null;
	}

}

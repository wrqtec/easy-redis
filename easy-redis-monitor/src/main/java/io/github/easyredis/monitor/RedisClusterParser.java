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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class RedisClusterParser {

	private static final Pattern SAFE = Pattern.compile("[a-zA-Z0-9_.:-]{1,128}");

	private static final List<String> NUMERIC_INFO = Arrays.asList("cluster_slots_assigned", "cluster_slots_ok",
			"cluster_slots_pfail", "cluster_slots_fail", "cluster_known_nodes", "cluster_size", "cluster_current_epoch",
			"cluster_my_epoch", "cluster_stats_messages_sent", "cluster_stats_messages_received");

	private RedisClusterParser() {
	}

	static ClusterStatus info(String raw) {
		if (raw == null || raw.length() > 1_048_576) {
			throw new IllegalArgumentException("invalid CLUSTER INFO response");
		}
		String state = null;
		Map<String, Long> numbers = new LinkedHashMap<>();
		for (String line : raw.split("[\\r\\n]+")) {
			String[] parts = line.split(":", 2);
			if (parts.length != 2) {
				continue;
			}
			if ("cluster_state".equals(parts[0]) && ("ok".equals(parts[1]) || "fail".equals(parts[1]))) {
				state = parts[1];
			}
			else if (NUMERIC_INFO.contains(parts[0])) {
				try {
					numbers.put(parts[0], Long.parseLong(parts[1]));
				}
				catch (NumberFormatException ignored) {
					// Ignore unexpected values instead of exposing raw server text.
				}
			}
		}
		return new ClusterStatus(state, numbers);
	}

	static List<ClusterNode> nodes(String raw, String fallbackHost) {
		if (raw == null || raw.length() > 1_048_576) {
			throw new IllegalArgumentException("invalid CLUSTER NODES response");
		}
		List<ClusterNode> nodes = new ArrayList<>();
		for (String line : raw.split("[\\r\\n]+")) {
			String[] fields = line.trim().split(" +");
			if (fields.length < 8 || !SAFE.matcher(fields[0]).matches()) {
				continue;
			}
			String address = fields[1].split("@", 2)[0].split(",", 2)[0];
			int colon = address.lastIndexOf(':');
			if (colon <= 0) {
				continue;
			}
			String host = address.substring(0, colon);
			if (host.startsWith("[") && host.endsWith("]")) {
				host = host.substring(1, host.length() - 1);
			}
			if (host.isEmpty()) {
				host = fallbackHost;
			}
			if (!SAFE.matcher(host).matches()) {
				continue;
			}
			try {
				int port = Integer.parseInt(address.substring(colon + 1));
				if (port < 1 || port > 65535 || !("connected".equals(fields[7]) || "disconnected".equals(fields[7]))) {
					continue;
				}
				List<String> flags = new ArrayList<>();
				for (String flag : fields[2].split(",")) {
					if (SAFE.matcher(flag).matches()) {
						flags.add(flag);
					}
				}
				String masterId = "-".equals(fields[3]) ? null : fields[3];
				if (masterId != null && !SAFE.matcher(masterId).matches()) {
					masterId = null;
				}
				List<String> slots = new ArrayList<>();
				for (int i = 8; i < fields.length; i++) {
					if (fields[i].matches("[0-9]{1,5}(-[0-9]{1,5})?")) {
						slots.add(fields[i]);
					}
				}
				nodes.add(new ClusterNode(fields[0], host, port, flags, masterId, fields[7], slots));
			}
			catch (NumberFormatException ignored) {
				// Ignore malformed rows.
			}
		}
		return Collections.unmodifiableList(nodes);
	}

}

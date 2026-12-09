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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable server-side view. Failure values are exception class names, never raw
 * messages.
 */
public final class ServerSnapshot {

	private final Map<String, ServerInfo> infoByNode;

	private final Map<String, String> failuresByNode;

	private final ClusterStatus clusterStatus;

	private final List<ClusterNode> clusterNodes;

	private final SentinelSnapshot sentinel;

	ServerSnapshot(Map<String, ServerInfo> infoByNode, Map<String, String> failuresByNode, ClusterStatus clusterStatus,
			List<ClusterNode> clusterNodes, SentinelSnapshot sentinel) {
		this.infoByNode = Collections.unmodifiableMap(new LinkedHashMap<>(infoByNode));
		this.failuresByNode = Collections.unmodifiableMap(new LinkedHashMap<>(failuresByNode));
		this.clusterStatus = clusterStatus;
		this.clusterNodes = Collections.unmodifiableList(new ArrayList<>(clusterNodes));
		this.sentinel = sentinel;
	}

	static ServerSnapshot standalone(String node, ServerInfo info) {
		return new ServerSnapshot(Collections.singletonMap(node, info), Collections.emptyMap(), null,
				Collections.emptyList(), null);
	}

	public Map<String, ServerInfo> getInfoByNode() {
		return this.infoByNode;
	}

	public Map<String, String> getFailuresByNode() {
		return this.failuresByNode;
	}

	public ClusterStatus getClusterStatus() {
		return this.clusterStatus;
	}

	public List<ClusterNode> getClusterNodes() {
		return this.clusterNodes;
	}

	public SentinelSnapshot getSentinel() {
		return this.sentinel;
	}

}

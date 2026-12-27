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
package io.github.easyredis.autoconfigure.boot4;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import io.github.easyredis.monitor.ClientMetricsMonitor;
import io.github.easyredis.monitor.ClientMetricsSnapshot;
import io.github.easyredis.monitor.ClientTrendSnapshot;
import io.github.easyredis.monitor.ServerMonitorGroup;
import io.github.easyredis.monitor.ServerMonitorSnapshot;
import io.github.easyredis.monitor.ServerSnapshot;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only API exposing only sanitized monitor DTOs. */
@RestController
@RequestMapping("/easy-redis/monitor/api")
public class EasyRedisMonitorController {

	private final ServerMonitorGroup servers;

	private final ClientMetricsMonitor clients;

	private final EasyRedisMonitorProperties properties;

	public EasyRedisMonitorController(ServerMonitorGroup servers, ClientMetricsMonitor clients,
			EasyRedisMonitorProperties properties) {
		this.servers = servers;
		this.clients = clients;
		this.properties = properties;
	}

	@GetMapping("/overview")
	public Map<String, Object> overview() {
		Set<String> instances = new TreeSet<>(this.servers.instanceNames());
		instances.addAll(this.clients.instanceNames());
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("scope", "PROCESS_INSTANCE");
		result.put("application", this.properties.getApplicationName());
		result.put("pod", this.properties.getPodName());
		result.put("scrapeTime", Instant.now());
		result.put("instances", instances);
		return result;
	}

	@GetMapping("/servers/{instance}")
	public ResponseEntity<ServerMonitorSnapshot> server(@PathVariable("instance") String instance) {
		return response(this.servers.snapshot(instance));
	}

	@GetMapping("/servers/{instance}/nodes")
	public ResponseEntity<?> nodes(@PathVariable("instance") String instance) {
		return serverSection(instance, "nodes");
	}

	@GetMapping("/servers/{instance}/cluster")
	public ResponseEntity<?> cluster(@PathVariable("instance") String instance) {
		return serverSection(instance, "cluster");
	}

	@GetMapping("/servers/{instance}/sentinel")
	public ResponseEntity<?> sentinel(@PathVariable("instance") String instance) {
		return serverSection(instance, "sentinel");
	}

	@GetMapping("/clients/{instance}")
	public ResponseEntity<ClientMetricsSnapshot> client(@PathVariable("instance") String instance) {
		return response(this.clients.snapshot(instance));
	}

	@GetMapping("/clients/{instance}/trends")
	public ResponseEntity<ClientTrendSnapshot> trends(@PathVariable("instance") String instance) {
		return response(this.clients.trends(instance));
	}

	private ResponseEntity<?> serverSection(String instance, String section) {
		ServerMonitorSnapshot monitor = this.servers.snapshot(instance);
		ServerSnapshot server = monitor == null ? null : monitor.getServer();
		if (server == null) {
			return ResponseEntity.notFound().build();
		}
		if ("nodes".equals(section)) {
			return ResponseEntity.ok(server.getInfoByNode());
		}
		if ("sentinel".equals(section)) {
			return response(server.getSentinel());
		}
		if (server.getClusterStatus() == null) {
			return ResponseEntity.notFound().build();
		}
		Map<String, Object> cluster = new LinkedHashMap<>();
		cluster.put("status", server.getClusterStatus());
		cluster.put("nodes", server.getClusterNodes());
		return ResponseEntity.ok(cluster);
	}

	private static <T> ResponseEntity<T> response(T body) {
		return body == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(body);
	}

}

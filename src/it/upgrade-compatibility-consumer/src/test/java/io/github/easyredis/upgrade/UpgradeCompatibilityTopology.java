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
package io.github.easyredis.upgrade;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTopology;

/** Immutable topology exchange between the test driver and isolated revision JVMs. */
final class UpgradeCompatibilityTopology {

	private UpgradeCompatibilityTopology() {
	}

	static Path write(Path evidenceDir, RedisTopology topology) throws IOException {
		Properties properties = new Properties();
		properties.setProperty("mode", topology.getMode().name());
		if (topology.getMasterName() != null) {
			properties.setProperty("masterName", topology.getMasterName());
		}
		List<RedisNode> nodes = topology.getNodes();
		properties.setProperty("nodeCount", Integer.toString(nodes.size()));
		for (int i = 0; i < nodes.size(); i++) {
			RedisNode node = nodes.get(i);
			String prefix = "node." + i + '.';
			properties.setProperty(prefix + "id", node.getId());
			properties.setProperty(prefix + "role", node.getRole().name());
			putEndpoint(properties, prefix + "internal.", node.getInternalEndpoint());
			putEndpoint(properties, prefix + "direct.", node.getDirectEndpoint());
			putEndpoint(properties, prefix + "client.", node.getClientEndpoint());
			List<RedisEndpoint> additional = node.getAnnouncedEndpoints()
				.stream()
				.filter((endpoint) -> !endpoint.equals(node.getInternalEndpoint()))
				.collect(Collectors.toList());
			properties.setProperty(prefix + "announcedCount", Integer.toString(additional.size()));
			for (int j = 0; j < additional.size(); j++) {
				putEndpoint(properties, prefix + "announced." + j + '.', additional.get(j));
			}
		}
		Path file = evidenceDir.resolve("redis-topology.properties");
		try (OutputStream output = Files.newOutputStream(file)) {
			properties.store(output, "ER-512 immutable Redis topology");
		}
		return file;
	}

	static RedisTopology read(Path file) throws IOException {
		Properties properties = new Properties();
		try (InputStream input = Files.newInputStream(file)) {
			properties.load(input);
		}
		RedisDeploymentMode mode = RedisDeploymentMode.valueOf(required(properties, "mode"));
		String masterName = properties.getProperty("masterName");
		if (mode == RedisDeploymentMode.SENTINEL && (masterName == null || masterName.isBlank())) {
			throw new IllegalArgumentException("Sentinel topology requires masterName");
		}
		int nodeCount = count(properties, "nodeCount", 64);
		List<RedisNode> nodes = new ArrayList<>(nodeCount);
		for (int i = 0; i < nodeCount; i++) {
			String prefix = "node." + i + '.';
			int announcedCount = count(properties, prefix + "announcedCount", 16);
			List<RedisEndpoint> announced = new ArrayList<>(announcedCount);
			for (int j = 0; j < announcedCount; j++) {
				announced.add(endpoint(properties, prefix + "announced." + j + '.'));
			}
			nodes.add(new RedisNode(required(properties, prefix + "id"),
					RedisNodeRole.valueOf(required(properties, prefix + "role")),
					endpoint(properties, prefix + "internal."), endpoint(properties, prefix + "direct."),
					endpoint(properties, prefix + "client."), announced));
		}
		return RedisTopology.of(mode, masterName, nodes);
	}

	static String endpoints(List<RedisNode> nodes) {
		if (nodes.isEmpty()) {
			throw new IllegalArgumentException("Topology endpoint list must not be empty");
		}
		return nodes.stream().map((node) -> node.getClientEndpoint().toString()).collect(Collectors.joining(","));
	}

	private static void putEndpoint(Properties properties, String prefix, RedisEndpoint endpoint) {
		properties.setProperty(prefix + "host", endpoint.getHost());
		properties.setProperty(prefix + "port", Integer.toString(endpoint.getPort()));
	}

	private static RedisEndpoint endpoint(Properties properties, String prefix) {
		return new RedisEndpoint(required(properties, prefix + "host"),
				Integer.parseInt(required(properties, prefix + "port")));
	}

	private static int count(Properties properties, String name, int maximum) {
		int value = Integer.parseInt(required(properties, name));
		if (value < 0 || value > maximum) {
			throw new IllegalArgumentException(name + " must be between 0 and " + maximum);
		}
		return value;
	}

	private static String required(Properties properties, String name) {
		String value = properties.getProperty(name);
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("Missing Redis topology property " + name);
		}
		return value;
	}

}

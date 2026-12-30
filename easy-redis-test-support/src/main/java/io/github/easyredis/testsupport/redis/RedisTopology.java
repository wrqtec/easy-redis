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
package io.github.easyredis.testsupport.redis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable view of all direct, proxied and announced addresses in a running fixture. Use
 * {@link #addressResolver() addressResolver} to translate addresses returned by Sentinel
 * or Cluster discovery into host-reachable endpoints.
 *
 * @author Easy Redis contributors
 */
public final class RedisTopology {

	private final RedisDeploymentMode mode;

	private final String masterName;

	private final List<RedisNode> nodes;

	private final Map<String, RedisNode> nodesById;

	RedisTopology(RedisDeploymentMode mode, String masterName, List<RedisNode> nodes) {
		this.mode = Objects.requireNonNull(mode, "mode must not be null");
		this.masterName = masterName;
		this.nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
		Map<String, RedisNode> byId = new LinkedHashMap<>();
		for (RedisNode node : nodes) {
			if (byId.put(node.getId(), node) != null) {
				throw new IllegalArgumentException("Duplicate Redis node id: " + node.getId());
			}
		}
		this.nodesById = Collections.unmodifiableMap(byId);
	}

	/**
	 * Create a topology value object, primarily for custom fixtures and tests.
	 * @param mode the deployment mode
	 * @param masterName the Sentinel master name, or {@code null} for other modes
	 * @param nodes all nodes in the topology
	 * @return an immutable topology
	 */
	public static RedisTopology of(RedisDeploymentMode mode, String masterName, List<RedisNode> nodes) {
		Objects.requireNonNull(nodes, "nodes must not be null");
		if (nodes.isEmpty()) {
			throw new IllegalArgumentException("Redis topology must contain at least one node");
		}
		return new RedisTopology(mode, masterName, nodes);
	}

	/**
	 * Return the deployment mode.
	 * @return the mode
	 */
	public RedisDeploymentMode getMode() {
		return this.mode;
	}

	/**
	 * Return the Sentinel master name.
	 * @return the master name for Sentinel, otherwise {@code null}
	 */
	public String getMasterName() {
		return this.masterName;
	}

	/**
	 * Return every Redis and Sentinel node in creation order.
	 * @return an immutable node list
	 */
	public List<RedisNode> getNodes() {
		return this.nodes;
	}

	/**
	 * Return all nodes with the requested role.
	 * @param role the role to select
	 * @return an immutable filtered list
	 */
	public List<RedisNode> getNodes(RedisNodeRole role) {
		Objects.requireNonNull(role, "role must not be null");
		List<RedisNode> result = new ArrayList<>();
		for (RedisNode node : this.nodes) {
			if (node.getRole() == role) {
				result.add(node);
			}
		}
		return Collections.unmodifiableList(result);
	}

	/**
	 * Look up a node by its stable identifier.
	 * @param id the node identifier
	 * @return the node
	 * @throws IllegalArgumentException if no such node exists
	 */
	public RedisNode getNode(String id) {
		RedisNode node = this.nodesById.get(id);
		if (node == null) {
			throw new IllegalArgumentException("Unknown Redis node: " + id);
		}
		return node;
	}

	/**
	 * Return the first master. Standalone and master-replica fixtures have exactly one;
	 * Cluster fixtures have three and expose all of them through role lookup.
	 * @return the first master node
	 */
	public RedisNode getMaster() {
		return getNodes(RedisNodeRole.MASTER).get(0);
	}

	/**
	 * Return the default seed endpoint for raw clients.
	 * @return the first master client endpoint, or the first Sentinel for Sentinel mode
	 */
	public RedisEndpoint getSeedEndpoint() {
		if (this.mode == RedisDeploymentMode.SENTINEL) {
			return getNodes(RedisNodeRole.SENTINEL).get(0).getClientEndpoint();
		}
		return getMaster().getClientEndpoint();
	}

	/**
	 * Return an address resolver backed by this topology's announce mappings.
	 * @return a new resolver
	 */
	public RedisAddressResolver addressResolver() {
		return new RedisAddressResolver(this);
	}

	@Override
	public String toString() {
		return "RedisTopology[mode=" + this.mode + ", masterName=" + this.masterName + ", nodes=" + this.nodes + ']';
	}

}

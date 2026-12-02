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

import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Resolves container-network addresses returned by {@code CLUSTER NODES},
 * {@code CLUSTER SLOTS} and Sentinel into endpoints reachable from the test host. This is
 * deliberately used by the M0 contract rather than assuming that a successful PING to a
 * seed proves that discovered addresses are usable.
 *
 * @author Easy Redis contributors
 */
public final class RedisAddressResolver {

	private final Map<RedisEndpoint, RedisNode> byInternalEndpoint;

	private final boolean preferProxy;

	/**
	 * Create a resolver that returns normal client endpoints, including proxies.
	 * @param topology the running topology
	 */
	public RedisAddressResolver(RedisTopology topology) {
		this(topology, true);
	}

	private RedisAddressResolver(RedisTopology topology, boolean preferProxy) {
		Objects.requireNonNull(topology, "topology must not be null");
		this.preferProxy = preferProxy;
		this.byInternalEndpoint = new LinkedHashMap<>();
		for (RedisNode node : topology.getNodes()) {
			for (RedisEndpoint announced : node.getAnnouncedEndpoints()) {
				RedisNode previous = this.byInternalEndpoint.put(announced, node);
				if (previous != null) {
					throw new IllegalArgumentException("Duplicate internal endpoint: " + announced);
				}
			}
		}
	}

	/**
	 * Resolve a discovered address to a normal client endpoint.
	 * @param advertisedHost the announced host name or IP
	 * @param advertisedPort the announced Redis or Sentinel port
	 * @return a host-reachable endpoint
	 * @throws IllegalArgumentException if the address is not part of this topology
	 */
	public RedisEndpoint resolve(String advertisedHost, int advertisedPort) {
		return resolve(new RedisEndpoint(advertisedHost, advertisedPort));
	}

	/**
	 * Resolve a discovered address to a normal client endpoint.
	 * @param advertised the announced endpoint
	 * @return a host-reachable endpoint
	 */
	public RedisEndpoint resolve(RedisEndpoint advertised) {
		return nodeFor(advertised).getClientEndpoint();
	}

	/**
	 * Resolve a discovered address while bypassing Toxiproxy. This is useful for control
	 * operations while a client-facing partition is active.
	 * @param advertised the announced endpoint
	 * @return the host-mapped direct endpoint
	 */
	public RedisEndpoint resolveDirect(RedisEndpoint advertised) {
		return nodeFor(advertised).getDirectEndpoint();
	}

	/**
	 * Resolve a socket address returned by Lettuce Sentinel commands.
	 * @param address the discovered socket address
	 * @return a host-reachable endpoint
	 */
	public RedisEndpoint resolve(InetSocketAddress address) {
		Objects.requireNonNull(address, "address must not be null");
		String host = address.getHostString();
		if (host.startsWith("/")) {
			host = host.substring(1);
		}
		return resolve(host, address.getPort());
	}

	/**
	 * Return whether resolved endpoints prefer proxies over direct mappings.
	 * @return {@code true} for normal client resolution
	 */
	public boolean isPreferProxy() {
		return this.preferProxy;
	}

	private RedisNode nodeFor(RedisEndpoint advertised) {
		Objects.requireNonNull(advertised, "advertised must not be null");
		RedisNode node = this.byInternalEndpoint.get(advertised);
		if (node == null) {
			throw new IllegalArgumentException("Address " + advertised
					+ " was not announced by this fixture; refusing to connect to an unverified address");
		}
		return node;
	}

}

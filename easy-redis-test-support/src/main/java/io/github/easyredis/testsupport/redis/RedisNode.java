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
import java.util.List;
import java.util.Objects;

/**
 * Immutable connection information for one container in a Redis fixture.
 *
 * @author Easy Redis contributors
 */
public final class RedisNode {

	private final String id;

	private final RedisNodeRole role;

	private final RedisEndpoint internalEndpoint;

	private final List<RedisEndpoint> announcedEndpoints;

	private final RedisEndpoint directEndpoint;

	private final RedisEndpoint clientEndpoint;

	/**
	 * Create node connection information.
	 * @param id the stable node identifier within the fixture
	 * @param role the Redis role
	 * @param internalEndpoint the address announced on the container network
	 * @param directEndpoint the host-mapped address bypassing Toxiproxy
	 * @param clientEndpoint the default test-client address, possibly Toxiproxy-backed
	 */
	public RedisNode(String id, RedisNodeRole role, RedisEndpoint internalEndpoint, RedisEndpoint directEndpoint,
			RedisEndpoint clientEndpoint) {
		this(id, role, internalEndpoint, directEndpoint, clientEndpoint, Collections.<RedisEndpoint>emptyList());
	}

	/**
	 * Create node connection information with additional verified container-network
	 * addresses.
	 * @param id the stable node identifier within the fixture
	 * @param role the Redis role
	 * @param internalEndpoint the primary address announced on the container network
	 * @param directEndpoint the host-mapped address bypassing Toxiproxy
	 * @param clientEndpoint the default test-client address, possibly Toxiproxy-backed
	 * @param additionalAnnouncedEndpoints additional addresses such as the container IP
	 */
	public RedisNode(String id, RedisNodeRole role, RedisEndpoint internalEndpoint, RedisEndpoint directEndpoint,
			RedisEndpoint clientEndpoint, List<RedisEndpoint> additionalAnnouncedEndpoints) {
		if (id == null || id.trim().isEmpty()) {
			throw new IllegalArgumentException("Redis node id must not be blank");
		}
		this.id = id;
		this.role = Objects.requireNonNull(role, "role must not be null");
		this.internalEndpoint = Objects.requireNonNull(internalEndpoint, "internalEndpoint must not be null");
		this.directEndpoint = Objects.requireNonNull(directEndpoint, "directEndpoint must not be null");
		this.clientEndpoint = Objects.requireNonNull(clientEndpoint, "clientEndpoint must not be null");
		Objects.requireNonNull(additionalAnnouncedEndpoints, "additionalAnnouncedEndpoints must not be null");
		List<RedisEndpoint> announced = new ArrayList<>();
		announced.add(internalEndpoint);
		for (RedisEndpoint endpoint : additionalAnnouncedEndpoints) {
			RedisEndpoint verified = Objects.requireNonNull(endpoint, "announced endpoint must not be null");
			if (!announced.contains(verified)) {
				announced.add(verified);
			}
		}
		this.announcedEndpoints = Collections.unmodifiableList(announced);
	}

	/**
	 * Return the stable node identifier, such as {@code master-0}.
	 * @return the node id
	 */
	public String getId() {
		return this.id;
	}

	/**
	 * Return the configured role.
	 * @return the role
	 */
	public RedisNodeRole getRole() {
		return this.role;
	}

	/**
	 * Return the container-network address used in Redis announce responses.
	 * @return the internal address
	 */
	public RedisEndpoint getInternalEndpoint() {
		return this.internalEndpoint;
	}

	/**
	 * Return every verified container-network address that discovery may announce.
	 * @return immutable announced addresses, including the primary internal endpoint
	 */
	public List<RedisEndpoint> getAnnouncedEndpoints() {
		return this.announcedEndpoints;
	}

	/**
	 * Return the host-mapped address that bypasses fault-injection proxies.
	 * @return the direct address
	 */
	public RedisEndpoint getDirectEndpoint() {
		return this.directEndpoint;
	}

	/**
	 * Return the address tests should normally use. It is the direct address when
	 * Toxiproxy is disabled and the proxy-mapped address otherwise.
	 * @return the client address
	 */
	public RedisEndpoint getClientEndpoint() {
		return this.clientEndpoint;
	}

	RedisNode withClientEndpoint(RedisEndpoint endpoint) {
		return new RedisNode(this.id, this.role, this.internalEndpoint, this.directEndpoint, endpoint,
				this.announcedEndpoints);
	}

	@Override
	public String toString() {
		return this.id + "[" + this.role + ", internal=" + this.internalEndpoint + ", direct=" + this.directEndpoint
				+ ", client=" + this.clientEndpoint + ']';
	}

}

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

import java.time.Duration;
import java.util.Objects;

import io.lettuce.core.RedisURI;

/**
 * An immutable host and port pair. An endpoint may be container-internal, host-mapped, or
 * routed through Toxiproxy; its context determines reachability.
 *
 * @author Easy Redis contributors
 */
public final class RedisEndpoint {

	private final String host;

	private final int port;

	/**
	 * Create an endpoint.
	 * @param host a non-blank host name or IP address
	 * @param port a port between 1 and 65535
	 */
	public RedisEndpoint(String host, int port) {
		if (host == null || host.trim().isEmpty()) {
			throw new IllegalArgumentException("Redis endpoint host must not be blank");
		}
		if (port < 1 || port > 65535) {
			throw new IllegalArgumentException("Redis endpoint port must be between 1 and 65535");
		}
		this.host = host;
		this.port = port;
	}

	/**
	 * Create an endpoint.
	 * @param host the host name
	 * @param port the port
	 * @return a new endpoint
	 */
	public static RedisEndpoint of(String host, int port) {
		return new RedisEndpoint(host, port);
	}

	/**
	 * Return the host name or IP address.
	 * @return the host
	 */
	public String getHost() {
		return this.host;
	}

	/**
	 * Return the TCP port.
	 * @return the port
	 */
	public int getPort() {
		return this.port;
	}

	/**
	 * Convert this endpoint to a Lettuce URI with a bounded operation timeout.
	 * @param timeout the connect and command timeout
	 * @return a Lettuce URI
	 */
	public RedisURI toRedisUri(Duration timeout) {
		Objects.requireNonNull(timeout, "timeout must not be null");
		if (timeout.isZero() || timeout.isNegative()) {
			throw new IllegalArgumentException("timeout must be positive");
		}
		return new RedisURI(this.host, this.port, timeout);
	}

	@Override
	public boolean equals(Object other) {
		if (this == other) {
			return true;
		}
		if (!(other instanceof RedisEndpoint)) {
			return false;
		}
		RedisEndpoint that = (RedisEndpoint) other;
		return this.port == that.port && this.host.equals(that.host);
	}

	@Override
	public int hashCode() {
		return Objects.hash(this.host, this.port);
	}

	@Override
	public String toString() {
		return this.host + ':' + this.port;
	}

}

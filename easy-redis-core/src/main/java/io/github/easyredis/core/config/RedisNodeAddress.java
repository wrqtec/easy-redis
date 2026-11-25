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
package io.github.easyredis.core.config;

import java.util.Locale;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * An immutable host and port pair identifying one Redis or Sentinel node. Addresses are
 * treated as sensitive operational data: they may appear in startup summaries but not in
 * health details.
 *
 * @author Easy Redis contributors
 */
public final class RedisNodeAddress {

	private final String host;

	private final int port;

	private RedisNodeAddress(String host, int port) {
		this.host = host;
		this.port = port;
	}

	/**
	 * Create an address.
	 * @param host a non-blank host name or IP address
	 * @param port a port between 1 and 65535
	 * @return the address
	 */
	public static RedisNodeAddress of(String host, int port) {
		if (host == null || host.trim().isEmpty()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"Redis node host must not be blank");
		}
		if (port < 1 || port > 65535) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"Redis node port must be between 1 and 65535, got " + port);
		}
		return new RedisNodeAddress(host.trim(), port);
	}

	/**
	 * Parse {@code host:port}. IPv6 literals must use brackets, e.g. {@code [::1]:6379}.
	 * @param value the configured value
	 * @return the parsed address
	 */
	public static RedisNodeAddress parse(String value) {
		if (value == null || value.trim().isEmpty()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"Redis node address must not be blank");
		}
		String trimmed = value.trim();
		int colon = trimmed.lastIndexOf(':');
		if (colon <= 0 || colon == trimmed.length() - 1) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"Redis node address must be 'host:port', got '" + trimmed + "'");
		}
		String host = trimmed.substring(0, colon);
		if (host.startsWith("[") && host.endsWith("]")) {
			host = host.substring(1, host.length() - 1);
		}
		final int port;
		try {
			port = Integer.parseInt(trimmed.substring(colon + 1));
		}
		catch (NumberFormatException ex) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"Redis node port is not a number in '" + trimmed + "'");
		}
		return of(host, port);
	}

	/**
	 * Return the host name or IP address.
	 * @return the host
	 */
	public String getHost() {
		return this.host;
	}

	/**
	 * Return the port.
	 * @return the port
	 */
	public int getPort() {
		return this.port;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof RedisNodeAddress)) {
			return false;
		}
		RedisNodeAddress other = (RedisNodeAddress) obj;
		return this.host.equalsIgnoreCase(other.host) && this.port == other.port;
	}

	@Override
	public int hashCode() {
		return 31 * this.host.toLowerCase(Locale.ROOT).hashCode() + this.port;
	}

	@Override
	public String toString() {
		return this.host + ':' + this.port;
	}

}

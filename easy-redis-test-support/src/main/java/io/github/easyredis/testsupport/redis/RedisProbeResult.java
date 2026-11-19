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

/**
 * Immutable outcome of a raw Lettuce connectivity or discovery probe.
 *
 * @author Easy Redis contributors
 */
public final class RedisProbeResult {

	private final RedisEndpoint endpoint;

	private final boolean successful;

	private final String response;

	private final String error;

	private final long elapsedNanos;

	private final List<RedisEndpoint> discoveredEndpoints;

	private final Map<String, String> attributes;

	RedisProbeResult(RedisEndpoint endpoint, boolean successful, String response, String error, long elapsedNanos,
			List<RedisEndpoint> discoveredEndpoints, Map<String, String> attributes) {
		this.endpoint = endpoint;
		this.successful = successful;
		this.response = response;
		this.error = error;
		this.elapsedNanos = elapsedNanos;
		this.discoveredEndpoints = Collections.unmodifiableList(new ArrayList<>(discoveredEndpoints));
		this.attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
	}

	/**
	 * Return the host-reachable endpoint that was probed.
	 * @return the endpoint
	 */
	public RedisEndpoint getEndpoint() {
		return this.endpoint;
	}

	/**
	 * Return whether the complete probe, not merely a socket connect, succeeded.
	 * @return {@code true} on success
	 */
	public boolean isSuccessful() {
		return this.successful;
	}

	/**
	 * Return the Redis response or a concise probe summary.
	 * @return the response, possibly {@code null} on failure
	 */
	public String getResponse() {
		return this.response;
	}

	/**
	 * Return the captured failure.
	 * @return the error text, or {@code null} on success
	 */
	public String getError() {
		return this.error;
	}

	/**
	 * Return elapsed wall-clock time in nanoseconds.
	 * @return elapsed nanoseconds
	 */
	public long getElapsedNanos() {
		return this.elapsedNanos;
	}

	/**
	 * Return addresses advertised by Redis during the probe.
	 * @return immutable discovered addresses
	 */
	public List<RedisEndpoint> getDiscoveredEndpoints() {
		return this.discoveredEndpoints;
	}

	/**
	 * Return role, replication and cluster details gathered by the probe.
	 * @return immutable string attributes
	 */
	public Map<String, String> getAttributes() {
		return this.attributes;
	}

	/**
	 * Throw a descriptive exception when this probe failed.
	 * @return this result for fluent assertions
	 */
	public RedisProbeResult requireSuccess() {
		if (!this.successful) {
			throw new IllegalStateException("Redis probe against " + this.endpoint + " failed: " + this.error);
		}
		return this;
	}

	@Override
	public String toString() {
		return "RedisProbe[endpoint=" + this.endpoint + ", successful=" + this.successful + ", response="
				+ this.response + ", error=" + this.error + ", elapsedNanos=" + this.elapsedNanos + ", discovered="
				+ this.discoveredEndpoints + ", attributes=" + this.attributes + ']';
	}

}

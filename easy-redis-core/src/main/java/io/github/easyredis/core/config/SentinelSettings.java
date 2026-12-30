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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Immutable Sentinel-mode settings: the monitored master name, the Sentinel node list and
 * <em>separate</em> credentials for the Sentinels themselves. Business credentials for
 * the Redis data nodes live on the owning instance configuration.
 *
 * @author Easy Redis contributors
 */
public final class SentinelSettings {

	private final String masterId;

	private final List<RedisNodeAddress> nodes;

	private final Credentials sentinelCredentials;

	private SentinelSettings(String masterId, List<RedisNodeAddress> nodes, Credentials sentinelCredentials) {
		this.masterId = masterId;
		this.nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
		this.sentinelCredentials = sentinelCredentials;
	}

	/**
	 * Create and validate Sentinel settings.
	 * @param masterId the monitored master name, required
	 * @param nodes the Sentinel node addresses, at least one
	 * @param sentinelCredentials credentials for the Sentinel nodes, or
	 * {@link Credentials#NONE NONE}
	 * @return validated settings
	 */
	public static SentinelSettings of(String masterId, List<RedisNodeAddress> nodes, Credentials sentinelCredentials) {
		if (masterId == null || masterId.trim().isEmpty()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_SENTINEL_MASTER_REQUIRED,
					"sentinel.master is required in sentinel mode: the monitored master name must be configured");
		}
		if (nodes == null || nodes.isEmpty()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_NO_NODES,
					"sentinel mode requires at least one sentinel node address");
		}
		return new SentinelSettings(masterId.trim(), nodes,
				(sentinelCredentials != null) ? sentinelCredentials : Credentials.NONE);
	}

	/**
	 * Return the monitored master name.
	 * @return the master id
	 */
	public String getMasterId() {
		return this.masterId;
	}

	/**
	 * Return the Sentinel node addresses.
	 * @return immutable node list
	 */
	public List<RedisNodeAddress> getNodes() {
		return this.nodes;
	}

	/**
	 * Return the credentials used against the Sentinel nodes. These are never the
	 * business Redis credentials.
	 * @return sentinel credentials
	 */
	public Credentials getSentinelCredentials() {
		return this.sentinelCredentials;
	}

}

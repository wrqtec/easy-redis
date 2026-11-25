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
 * Redis deployment topologies supported by an instance. The configuration property id is
 * the external contract used in YAML/properties files.
 *
 * @author Easy Redis contributors
 */
public enum RedisMode {

	/**
	 * A single Redis node.
	 */
	STANDALONE("standalone"),

	/**
	 * Static master-replica wiring without automatic failover.
	 */
	MASTER_REPLICA("master-replica"),

	/**
	 * Sentinel-managed failover.
	 */
	SENTINEL("sentinel"),

	/**
	 * Redis Cluster with 16384 hash slots.
	 */
	CLUSTER("cluster");

	private final String propertyId;

	RedisMode(String propertyId) {
		this.propertyId = propertyId;
	}

	/**
	 * Return the external property id, e.g. {@code master-replica}.
	 * @return the property id
	 */
	public String propertyId() {
		return this.propertyId;
	}

	/**
	 * Resolve a mode from its property id, case-insensitively.
	 * @param propertyId the configured value
	 * @param instanceName the instance being configured, for error context
	 * @return the matching mode
	 * @throws EasyRedisConfigurationException if the value matches no mode
	 */
	public static RedisMode fromProperty(String propertyId, String instanceName) {
		if (propertyId != null) {
			String normalized = propertyId.trim().toLowerCase(Locale.ROOT);
			for (RedisMode mode : values()) {
				if (mode.propertyId.equals(normalized)
						|| mode.name().replace('_', '-').toLowerCase(Locale.ROOT).equals(normalized)) {
					return mode;
				}
			}
		}
		throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, instanceName,
				"Unsupported mode '" + propertyId + "'; expected one of standalone, master-replica, sentinel, cluster");
	}

}

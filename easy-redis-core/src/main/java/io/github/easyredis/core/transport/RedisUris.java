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
package io.github.easyredis.core.transport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.lettuce.core.RedisURI;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;

/**
 * Builds Lettuce {@link RedisURI}s from an {@link EasyRedisInstanceConfig}. Pure and
 * network-free so every mapping rule is unit-testable: TLS flags, per-database selection,
 * and the separation of business credentials from sentinel credentials.
 *
 * @author Easy Redis contributors
 */
final class RedisUris {

	private RedisUris() {
	}

	/**
	 * Build the data URIs for standalone, master-replica and cluster modes. In
	 * master-replica mode the first entry is the presumed master; Lettuce re-discovers
	 * roles at connect time.
	 * @param config the instance configuration
	 * @return immutable URI list, never empty for these modes
	 */
	static List<RedisURI> dataUris(EasyRedisInstanceConfig config) {
		List<RedisURI> uris = new ArrayList<>();
		for (RedisNodeAddress node : config.getNodes()) {
			RedisURI uri = RedisURI.create(node.getHost(), node.getPort());
			applyCommon(uri, config);
			uris.add(uri);
		}
		return Collections.unmodifiableList(uris);
	}

	/**
	 * Build the sentinel URI carrying every sentinel node, the monitored master name and
	 * both credential sets. Business credentials authenticate against the data nodes;
	 * sentinel credentials only against the sentinels.
	 * @param config the instance configuration (must be sentinel mode)
	 * @return the sentinel URI
	 */
	static RedisURI sentinelUri(EasyRedisInstanceConfig config) {
		SentinelSettings sentinel = config.getSentinel();
		List<RedisNodeAddress> nodes = sentinel.getNodes();
		RedisNodeAddress first = nodes.get(0);
		RedisURI.Builder builder = RedisURI.Builder.sentinel(first.getHost(), first.getPort(), sentinel.getMasterId());
		for (int i = 1; i < nodes.size(); i++) {
			RedisNodeAddress node = nodes.get(i);
			builder.withSentinel(node.getHost(), node.getPort());
		}
		builder.withDatabase(config.getDatabase());
		RedisURI uri = builder.build();
		// Lettuce keeps one child RedisURI per sentinel; sentinel credentials are set
		// on the children only and never leak into the data-node authentication.
		Credentials sentinelCredentials = sentinel.getSentinelCredentials();
		for (RedisURI sentinelNode : uri.getSentinels()) {
			if (sentinelCredentials.getUsername() != null) {
				sentinelNode.setUsername(sentinelCredentials.getUsername());
			}
			if (sentinelCredentials.getPassword() != null) {
				sentinelNode.setPassword(sentinelCredentials.getPassword());
			}
		}
		applyCommon(uri, config);
		return uri;
	}

	/** Build a direct data-node URI with the instance's normal data credentials. */
	static RedisURI directUri(EasyRedisInstanceConfig config, String host, int port) {
		RedisURI uri = RedisURI.create(host, port);
		applyCommon(uri, config);
		return uri;
	}

	private static void applyCommon(RedisURI uri, EasyRedisInstanceConfig config) {
		Credentials credentials = config.getCredentials();
		if (credentials.getUsername() != null) {
			uri.setUsername(credentials.getUsername());
		}
		if (credentials.getPassword() != null) {
			uri.setPassword(credentials.getPassword());
		}
		uri.setDatabase(config.getDatabase());
		uri.setTimeout(config.getCommandTimeout());
		if (config.getTls().isEnabled()) {
			uri.setSsl(true);
			uri.setVerifyPeer(config.getTls().isHostnameVerification());
		}
	}

}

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
			RedisURI.Builder builder = RedisURI.builder().withHost(node.getHost()).withPort(node.getPort());
			uris.add(applyCommon(builder, config).build());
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
		RedisURI.Builder builder = RedisURI.builder().withSentinelMasterId(sentinel.getMasterId());
		// Lettuce keeps one child RedisURI per sentinel; sentinel credentials are set
		// on the children only and never leak into the data-node authentication.
		for (RedisNodeAddress node : sentinel.getNodes()) {
			RedisURI.Builder child = RedisURI.builder()
				.withHost(node.getHost())
				.withPort(node.getPort())
				.withTimeout(config.getCommandTimeout());
			applyCredentials(child, sentinel.getSentinelCredentials());
			builder.withSentinel(child.build());
		}
		return applyCommon(builder, config).build();
	}

	/** Build a direct data-node URI with the instance's normal data credentials. */
	static RedisURI directUri(EasyRedisInstanceConfig config, String host, int port) {
		return applyCommon(RedisURI.builder().withHost(host).withPort(port), config).build();
	}

	private static RedisURI.Builder applyCommon(RedisURI.Builder builder, EasyRedisInstanceConfig config) {
		applyCredentials(builder, config.getCredentials());
		builder.withDatabase(config.getDatabase()).withTimeout(config.getCommandTimeout());
		if (config.getTls().isEnabled()) {
			builder.withSsl(true).withVerifyPeer(config.getTls().isHostnameVerification());
		}
		return builder;
	}

	private static void applyCredentials(RedisURI.Builder builder, Credentials credentials) {
		if (credentials.getUsername() != null && credentials.getPassword() != null) {
			builder.withAuthentication(credentials.getUsername(), credentials.getPassword());
		}
		else if (credentials.getPassword() != null) {
			builder.withPassword(credentials.getPassword());
		}
	}

}

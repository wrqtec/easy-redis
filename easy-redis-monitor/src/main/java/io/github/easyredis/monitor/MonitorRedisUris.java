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
package io.github.easyredis.monitor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import io.lettuce.core.RedisURI;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;

final class MonitorRedisUris {

	private MonitorRedisUris() {
	}

	static List<RedisURI> dataUris(EasyRedisInstanceConfig config, Duration timeout,
			MonitorAddressResolver addressResolver) {
		List<RedisURI> uris = new ArrayList<>();
		for (RedisNodeAddress node : config.getNodes()) {
			RedisNodeAddress resolved = addressResolver.resolve(node.getHost(), node.getPort());
			uris.add(dataUri(config, resolved.getHost(), resolved.getPort(), timeout));
		}
		return uris;
	}

	static RedisURI dataUri(EasyRedisInstanceConfig config, String host, int port, Duration timeout) {
		RedisURI uri = RedisURI.create(host, port);
		apply(uri, config.getCredentials());
		uri.setDatabase(config.getDatabase());
		uri.setTimeout(timeout);
		if (config.getTls().isEnabled()) {
			uri.setSsl(true);
			uri.setVerifyPeer(config.getTls().isHostnameVerification());
		}
		return uri;
	}

	static RedisURI sentinelUri(EasyRedisInstanceConfig config, Duration timeout,
			MonitorAddressResolver addressResolver) {
		SentinelSettings sentinel = config.getSentinel();
		List<RedisNodeAddress> nodes = sentinel.getNodes();
		RedisNodeAddress first = addressResolver.resolve(nodes.get(0).getHost(), nodes.get(0).getPort());
		RedisURI.Builder builder = RedisURI.Builder.sentinel(first.getHost(), first.getPort(), sentinel.getMasterId());
		for (int i = 1; i < nodes.size(); i++) {
			RedisNodeAddress node = addressResolver.resolve(nodes.get(i).getHost(), nodes.get(i).getPort());
			builder.withSentinel(node.getHost(), node.getPort());
		}
		builder.withDatabase(config.getDatabase());
		RedisURI uri = builder.build();
		for (RedisURI sentinelNode : uri.getSentinels()) {
			apply(sentinelNode, sentinel.getSentinelCredentials());
			sentinelNode.setTimeout(timeout);
		}
		apply(uri, config.getCredentials());
		uri.setTimeout(timeout);
		if (config.getTls().isEnabled()) {
			uri.setSsl(true);
			uri.setVerifyPeer(config.getTls().isHostnameVerification());
		}
		return uri;
	}

	private static void apply(RedisURI uri, Credentials credentials) {
		if (credentials.getUsername() != null) {
			uri.setUsername(credentials.getUsername());
		}
		if (credentials.getPassword() != null) {
			uri.setPassword(credentials.getPassword());
		}
	}

}

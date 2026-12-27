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
		RedisURI.Builder builder = RedisURI.builder().withHost(host).withPort(port);
		apply(builder, config.getCredentials());
		builder.withDatabase(config.getDatabase()).withTimeout(timeout);
		if (config.getTls().isEnabled()) {
			builder.withSsl(true).withVerifyPeer(config.getTls().isHostnameVerification());
		}
		return builder.build();
	}

	static RedisURI sentinelUri(EasyRedisInstanceConfig config, Duration timeout,
			MonitorAddressResolver addressResolver) {
		SentinelSettings sentinel = config.getSentinel();
		RedisURI.Builder builder = RedisURI.builder().withSentinelMasterId(sentinel.getMasterId());
		for (RedisNodeAddress node : sentinel.getNodes()) {
			RedisNodeAddress resolved = addressResolver.resolve(node.getHost(), node.getPort());
			RedisURI.Builder child = RedisURI.builder()
				.withHost(resolved.getHost())
				.withPort(resolved.getPort())
				.withTimeout(timeout);
			apply(child, sentinel.getSentinelCredentials());
			builder.withSentinel(child.build());
		}
		builder.withDatabase(config.getDatabase()).withTimeout(timeout);
		apply(builder, config.getCredentials());
		if (config.getTls().isEnabled()) {
			builder.withSsl(true).withVerifyPeer(config.getTls().isHostnameVerification());
		}
		return builder.build();
	}

	private static void apply(RedisURI.Builder builder, Credentials credentials) {
		if (credentials.getUsername() != null && credentials.getPassword() != null) {
			builder.withAuthentication(credentials.getUsername(), credentials.getPassword());
		}
		else if (credentials.getPassword() != null) {
			builder.withPassword(credentials.getPassword());
		}
	}

}

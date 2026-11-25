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
package io.github.easyredis.autoconfigure.boot2;

import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;

/**
 * Logs the INFO startup summary: one line per instance with mode, node count, pool limits
 * and the authentication matrix. Passwords, sentinel passwords and URI credentials never
 * appear — only their presence is reported.
 *
 * @author Easy Redis contributors
 */
final class StartupSummary {

	private static final Log logger = LogFactory.getLog(StartupSummary.class);

	private StartupSummary() {
	}

	/**
	 * Log the summary for the whole registry.
	 * @param registryConfig the validated registry configuration
	 */
	static void log(EasyRedisRegistryConfig registryConfig) {
		if (!logger.isInfoEnabled()) {
			return;
		}
		String primary = registryConfig.getPrimaryName();
		for (String name : registryConfig.getInstanceNames()) {
			logger.info(describe(registryConfig.getInstance(name), name.equals(primary)));
		}
	}

	/**
	 * Build the summary line of one instance. Guaranteed credential-free.
	 * @param config the instance configuration
	 * @param primary whether the instance is the primary
	 * @return the summary line
	 */
	static String describe(EasyRedisInstanceConfig config, boolean primary) {
		StringJoiner joiner = new StringJoiner(" ", "easy-redis instance '" + config.getName() + "':", "");
		joiner.add("mode=" + config.getMode().name().toLowerCase(Locale.ROOT));
		joiner.add("nodes=" + describeNodes(config));
		joiner.add("pool[max=" + config.getPool().getMaxActive() + ",maxIdle=" + config.getPool().getMaxIdle()
				+ ",minIdle=" + config.getPool().getMinIdle() + "]");
		joiner.add("auth=" + describeAuth(config));
		if (config.getTls().isEnabled()) {
			joiner.add("tls=on");
		}
		if (primary) {
			joiner.add("(primary)");
		}
		return joiner.toString();
	}

	private static String describeNodes(EasyRedisInstanceConfig config) {
		List<RedisNodeAddress> nodes = config.getNodes();
		return String.valueOf(nodes.size());
	}

	private static String describeAuth(EasyRedisInstanceConfig config) {
		Credentials credentials = config.getCredentials();
		StringBuilder auth = new StringBuilder("[user=");
		auth.append(credentials.getUsername() != null ? "set" : "none");
		auth.append(",password=");
		auth.append(credentials.isPresent() ? "set" : "none");
		SentinelSettings sentinel = config.getSentinel();
		if (sentinel != null) {
			Credentials sentinelCredentials = sentinel.getSentinelCredentials();
			auth.append(",sentinelUser=");
			auth.append(sentinelCredentials != null && sentinelCredentials.getUsername() != null ? "set" : "none");
			auth.append(",sentinelPassword=");
			auth.append(sentinelCredentials != null && sentinelCredentials.isPresent() ? "set" : "none");
		}
		return auth.append(']').toString();
	}

}

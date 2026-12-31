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
package io.github.easyredis.autoconfigure.boot4;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * Translates {@link EasyRedisConfigurationException} error codes into actionable failure
 * reports. Registered in {@code META-INF/spring.factories} under the
 * {@code org.springframework.boot.diagnostics.FailureAnalyzer} key.
 *
 * @author Easy Redis contributors
 */
final class EasyRedisFailureAnalyzer extends AbstractFailureAnalyzer<EasyRedisConfigurationException> {

	private static final String DOCS = "See docs/configuration/index.md (configuration model) and docs/operations/troubleshooting.md (auto-configuration troubleshooting)";

	@Override
	protected FailureAnalysis analyze(Throwable rootFailure, EasyRedisConfigurationException cause) {
		EasyRedisErrorCode code = cause.getErrorCode();
		String description = "[" + code.code() + "] " + code.summary()
				+ (cause.getMessage() != null ? "\n\n" + cause.getMessage() : "");
		String action = switch (code) {
			case CFG_NO_NODES -> "Configure at least one node: easy.redis.nodes=127.0.0.1:6379 "
					+ "(or easy.redis.instances.<name>.nodes for a named instance). " + DOCS;
			case CFG_SENTINEL_MASTER_REQUIRED -> "Sentinel mode requires the monitored master name: "
					+ "easy.redis.instances.<name>.sentinel.master=mymaster. " + DOCS;
			case CFG_CLUSTER_DATABASE -> "Redis Cluster only supports database 0 — remove easy.redis.database "
					+ "(or easy.redis.instances.<name>.database) for cluster instances. " + DOCS;
			case CFG_PRIMARY_INSTANCE_UNKNOWN -> "easy.redis.primary-instance must reference a configured instance "
					+ "(easy.redis.instances.<name> or the top-level default instance). " + DOCS;
			case CFG_UNKNOWN_INSTANCE -> "The requested instance is not configured. Check easy.redis.instances "
					+ "names and the qualifier on the injection point. " + DOCS;
			case CFG_NO_PRIMARY -> "Configure easy.redis.primary-instance, or define an instance named 'default' "
					+ "(top-level easy.redis.*), to enable unqualified injection. " + DOCS;
			case CFG_AMBIGUOUS_SPI -> "Keep exactly one candidate per layer: an instance-qualified bean "
					+ "(@EasyRedisInstance(\"<name>\")) or a single global bean. " + DOCS;
			case CFG_INVALID_INSTANCE_NAME -> "Instance names must match [a-z][a-z0-9-]*. " + DOCS;
			case CFG_RESERVED_INSTANCE_NAME -> "The instance name 'manager' is reserved. Choose another name. " + DOCS;
			case CFG_INVALID_TIMEOUT -> "Timeouts must be positive durations, e.g. connect-timeout=3s. " + DOCS;
			case CFG_INVALID_CAPACITY -> "Capacity values must be positive (max-in-flight, pool sizes, ...). " + DOCS;
			case CFG_READ_PREFERENCE_UNSUPPORTED -> "read-preference applies to replica/cluster instances only; "
					+ "standalone instances always use MASTER. " + DOCS;
			case CFG_INVALID_DURATION -> "Use ISO-8601 or simple duration formats, e.g. PT3S, 3s, 500ms. " + DOCS;
			case CFG_INVALID_VALUE ->
				"Fix the invalid value reported above; legal values are listed in the message. " + DOCS;
			default -> "Fix the configuration problem reported above. " + DOCS;
		};
		return new FailureAnalysis(description, action, cause);
	}

}

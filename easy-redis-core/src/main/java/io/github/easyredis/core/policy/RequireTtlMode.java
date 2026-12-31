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
package io.github.easyredis.core.policy;

/**
 * Policy for writes that carry no TTL ({@code easy.redis.ttl.require-ttl}). The default
 * is {@link #OFF OFF}: a general-purpose client must not forbid permanent data on behalf
 * of the business, while cache-style deployments should opt into {@link #WARN WARN} or
 * {@link #REJECT REJECT}.
 *
 * @author Easy Redis contributors
 */
public enum RequireTtlMode {

	/**
	 * Writes without TTL are accepted silently.
	 */
	OFF,

	/**
	 * Writes without TTL are accepted but reported through the warn channel.
	 */
	WARN,

	/**
	 * Writes without TTL are rejected with
	 * {@link io.github.easyredis.core.exception.TtlRequiredException}.
	 */
	REJECT

}

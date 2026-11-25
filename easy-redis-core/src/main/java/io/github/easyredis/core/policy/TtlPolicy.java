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

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Immutable TTL policy of an instance. Defaults: {@code require-ttl=OFF},
 * {@code existing-ttl=PRESERVE}. Enforcement happens in the Ops layer; internal component
 * lease keys follow their own documented retention semantics and are exempt.
 *
 * @author Easy Redis contributors
 */
public final class TtlPolicy {

	private static final TtlPolicy DEFAULTS = new TtlPolicy(RequireTtlMode.OFF, ExistingTtlMode.PRESERVE);

	private final RequireTtlMode requireTtl;

	private final ExistingTtlMode existingTtl;

	private TtlPolicy(RequireTtlMode requireTtl, ExistingTtlMode existingTtl) {
		this.requireTtl = requireTtl;
		this.existingTtl = existingTtl;
	}

	/**
	 * Return the default policy ({@code OFF}/{@code PRESERVE}).
	 * @return the shared default instance
	 */
	public static TtlPolicy defaults() {
		return DEFAULTS;
	}

	/**
	 * Build a policy. Both modes are required.
	 * @param requireTtl the require-ttl mode
	 * @param existingTtl the existing-ttl mode
	 * @return an immutable policy
	 */
	public static TtlPolicy of(RequireTtlMode requireTtl, ExistingTtlMode existingTtl) {
		if (requireTtl == null || existingTtl == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, null,
					"ttl policy modes must not be null", null);
		}
		if (requireTtl == RequireTtlMode.OFF && existingTtl == ExistingTtlMode.PRESERVE) {
			return DEFAULTS;
		}
		return new TtlPolicy(requireTtl, existingTtl);
	}

	/**
	 * The require-ttl mode.
	 * @return the mode, never null
	 */
	public RequireTtlMode getRequireTtl() {
		return this.requireTtl;
	}

	/**
	 * The existing-ttl mode.
	 * @return the mode, never null
	 */
	public ExistingTtlMode getExistingTtl() {
		return this.existingTtl;
	}

}

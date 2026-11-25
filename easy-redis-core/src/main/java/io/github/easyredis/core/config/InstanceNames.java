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

import java.util.regex.Pattern;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Instance naming rules. Names are {@code [a-z][a-z0-9-]*} — lowercase so they are
 * unambiguous in bean names, metrics tags and property paths. {@value #DEFAULT} and
 * {@value #MANAGER} are reserved for framework-internal use.
 *
 * @author Easy Redis contributors
 */
public final class InstanceNames {

	/**
	 * The reserved default instance name.
	 */
	public static final String DEFAULT = "default";

	/**
	 * The reserved manager instance name (framework internals).
	 */
	public static final String MANAGER = "manager";

	private static final Pattern PATTERN = Pattern.compile("[a-z][a-z0-9-]*");

	private InstanceNames() {
	}

	/**
	 * Validate an instance name.
	 * @param name the configured name
	 * @throws EasyRedisConfigurationException when the name is blank, malformed or
	 * reserved
	 */
	public static void validate(String name) {
		if (name == null || name.isEmpty()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_INSTANCE_NAME,
					"Instance name must not be blank");
		}
		if (!PATTERN.matcher(name).matches()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_INSTANCE_NAME,
					"Instance name '" + name + "' must match " + PATTERN.pattern()
							+ " (lowercase, start with a letter, digits and '-' allowed)");
		}
		if (isReserved(name)) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_RESERVED_INSTANCE_NAME,
					"Instance name '" + name + "' is reserved for framework use");
		}
	}

	/**
	 * Validate the default instance name, which is reserved but legal for the
	 * framework-created default instance.
	 * @param name the configured name
	 */
	public static void validateAllowingDefault(String name) {
		if (DEFAULT.equals(name)) {
			return;
		}
		validate(name);
	}

	/**
	 * Whether the name is reserved for framework use.
	 * @param name the name
	 * @return {@code true} when reserved
	 */
	public static boolean isReserved(String name) {
		return DEFAULT.equals(name) || MANAGER.equals(name);
	}

}

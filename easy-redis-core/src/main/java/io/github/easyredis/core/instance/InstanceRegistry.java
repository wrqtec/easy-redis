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
package io.github.easyredis.core.instance;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Registry of all instance contexts. Lookups never return {@code null} for a configured
 * name and never fall back to an implicit instance: an unknown name fails fast with
 * {@link EasyRedisErrorCode#CFG_UNKNOWN_INSTANCE CFG_UNKNOWN_INSTANCE}. The primary
 * instance is resolved exactly once from {@link EasyRedisRegistryConfig}.
 *
 * @author Easy Redis contributors
 */
public final class InstanceRegistry {

	private final Map<String, InstanceContext> contexts;

	private final String primaryName;

	private InstanceRegistry(Map<String, InstanceContext> contexts, String primaryName) {
		this.contexts = contexts;
		this.primaryName = primaryName;
	}

	/**
	 * Create a registry from a validated registry configuration.
	 * @param config the registry configuration
	 * @return the registry
	 */
	public static InstanceRegistry of(EasyRedisRegistryConfig config) {
		Map<String, InstanceContext> contexts = new LinkedHashMap<>();
		config.getInstances()
			.forEach((name, instanceConfig) -> contexts.put(name, new InstanceContext(instanceConfig)));
		return new InstanceRegistry(Collections.unmodifiableMap(contexts), config.getPrimaryName());
	}

	/**
	 * Return the context of a named instance.
	 * @param name the instance name
	 * @return the context, never {@code null}
	 * @throws EasyRedisConfigurationException when no such instance exists
	 */
	public InstanceContext get(String name) {
		InstanceContext context = this.contexts.get(name);
		if (context == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_UNKNOWN_INSTANCE,
					"Unknown redis instance '" + name + "' — configured instances: " + this.contexts.keySet());
		}
		return context;
	}

	/**
	 * Return the primary instance context.
	 * @return the primary context, never {@code null}
	 * @throws EasyRedisConfigurationException when no primary exists
	 */
	public InstanceContext getPrimary() {
		if (this.primaryName == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_NO_PRIMARY,
					"No primary redis instance: configure primary-instance or define an instance named 'default' "
							+ "(configured: " + this.contexts.keySet() + ')');
		}
		return this.contexts.get(this.primaryName);
	}

	/**
	 * Whether a primary instance exists.
	 * @return {@code true} when a primary was resolved
	 */
	public boolean hasPrimary() {
		return this.primaryName != null;
	}

	/**
	 * Return the primary instance name.
	 * @return the primary name, or {@code null} when there is no primary
	 */
	public String getPrimaryName() {
		return this.primaryName;
	}

	/**
	 * Return all instance names in declaration order.
	 * @return immutable name list
	 */
	public List<String> getInstanceNames() {
		return Collections.unmodifiableList(new ArrayList<>(this.contexts.keySet()));
	}

	/**
	 * Return all contexts keyed by name.
	 * @return immutable context map
	 */
	public Map<String, InstanceContext> getContexts() {
		return this.contexts;
	}

	/**
	 * Whether an instance with the given name exists.
	 * @param name the instance name
	 * @return {@code true} when present
	 */
	public boolean contains(String name) {
		return this.contexts.containsKey(name);
	}

}

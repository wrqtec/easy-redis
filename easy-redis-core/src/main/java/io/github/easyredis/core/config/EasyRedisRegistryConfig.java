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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Immutable configuration of the instance registry: the set of named instances plus the
 * resolution of the primary instance. Primary resolution (design §5.3): an explicitly
 * configured primary wins; otherwise a present {@code default} instance is primary;
 * otherwise there is no primary and primary-dependent injection fails fast at startup.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisRegistryConfig {

	private final Map<String, EasyRedisInstanceConfig> instances;

	private final String primaryName;

	private final String explicitPrimaryName;

	private final ClientResourcesSettings clientResources;

	private EasyRedisRegistryConfig(Map<String, EasyRedisInstanceConfig> instances, String primaryName,
			String explicitPrimaryName, ClientResourcesSettings clientResources) {
		this.instances = Collections.unmodifiableMap(new LinkedHashMap<>(instances));
		this.primaryName = primaryName;
		this.explicitPrimaryName = explicitPrimaryName;
		this.clientResources = clientResources;
	}

	/**
	 * Build and validate a registry configuration.
	 * @param instances the instance configurations, at least one
	 * @param explicitPrimary the explicitly configured primary instance name, or
	 * {@code null} for the documented fallback
	 * @return validated registry configuration
	 */
	public static EasyRedisRegistryConfig of(List<EasyRedisInstanceConfig> instances, String explicitPrimary) {
		return of(instances, explicitPrimary, ClientResourcesSettings.defaults());
	}

	/**
	 * Build and validate a registry configuration with shared client resource settings.
	 * @param instances the instance configurations, at least one
	 * @param explicitPrimary the explicitly configured primary instance name, or
	 * {@code null}
	 * @param clientResources shared managed resource settings
	 * @return validated registry configuration
	 */
	public static EasyRedisRegistryConfig of(List<EasyRedisInstanceConfig> instances, String explicitPrimary,
			ClientResourcesSettings clientResources) {
		if (clientResources == null) {
			throw new NullPointerException("clientResources");
		}
		if (instances == null || instances.isEmpty()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_NO_NODES,
					"At least one redis instance must be configured — easy-redis never starts with zero instances");
		}
		Map<String, EasyRedisInstanceConfig> byName = new LinkedHashMap<>();
		for (EasyRedisInstanceConfig instance : instances) {
			String name = instance.getName();
			if (byName.put(name, instance) != null) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_DUPLICATE_INSTANCE,
						"Duplicate instance name '" + name + "' — instance names must be unique");
			}
		}
		String primary = resolvePrimary(byName, explicitPrimary);
		return new EasyRedisRegistryConfig(byName, primary, explicitPrimary, clientResources);
	}

	private static String resolvePrimary(Map<String, EasyRedisInstanceConfig> byName, String explicitPrimary) {
		if (explicitPrimary != null && !explicitPrimary.trim().isEmpty()) {
			String primary = explicitPrimary.trim();
			if (!byName.containsKey(primary)) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_PRIMARY_INSTANCE_UNKNOWN,
						"Configured primary-instance '" + primary + "' does not match any configured instance "
								+ byName.keySet());
			}
			return primary;
		}
		if (byName.containsKey(InstanceNames.DEFAULT)) {
			return InstanceNames.DEFAULT;
		}
		return null;
	}

	/**
	 * Return all instances by name, in declaration order.
	 * @return immutable instance map
	 */
	public Map<String, EasyRedisInstanceConfig> getInstances() {
		return this.instances;
	}

	/**
	 * Return one instance configuration.
	 * @param name the instance name
	 * @return the configuration
	 * @throws EasyRedisConfigurationException when no such instance exists
	 */
	public EasyRedisInstanceConfig getInstance(String name) {
		EasyRedisInstanceConfig config = this.instances.get(name);
		if (config == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_UNKNOWN_INSTANCE,
					"Unknown redis instance '" + name + "' — configured instances: " + this.instances.keySet());
		}
		return config;
	}

	/**
	 * Return the resolved primary instance name.
	 * @return the primary name, or {@code null} when there is no primary
	 */
	public String getPrimaryName() {
		return this.primaryName;
	}

	/**
	 * Return the settings used to create shared, framework-owned client resources.
	 * @return immutable client resource settings
	 */
	public ClientResourcesSettings getClientResources() {
		return this.clientResources;
	}

	/**
	 * Return the primary instance configuration.
	 * @return the primary configuration
	 * @throws EasyRedisConfigurationException when no primary exists
	 */
	public EasyRedisInstanceConfig getPrimary() {
		if (this.primaryName == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_NO_PRIMARY,
					"No primary redis instance: configure primary-instance or define an instance named 'default' "
							+ "(configured: " + this.instances.keySet() + ')');
		}
		return this.instances.get(this.primaryName);
	}

	/**
	 * Whether a primary instance exists.
	 * @return {@code true} when a primary was resolved
	 */
	public boolean hasPrimary() {
		return this.primaryName != null;
	}

	/**
	 * Whether the primary was configured explicitly rather than resolved from the
	 * {@code default} fallback.
	 * @return {@code true} when explicit
	 */
	public boolean hasExplicitPrimary() {
		return this.explicitPrimaryName != null;
	}

	/**
	 * Return the instance names in declaration order.
	 * @return immutable name list
	 */
	public List<String> getInstanceNames() {
		return Collections.unmodifiableList(new ArrayList<>(this.instances.keySet()));
	}

}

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
package io.github.easyredis.core.config.spec;

import java.util.Map;

/**
 * Root binding DTO of the {@code easy.redis} property tree. This is a binding DTO, not
 * the runtime model: the inherited single-instance fields describe the implicit
 * {@code default} instance (created only when top-level connection properties — mode,
 * nodes or sentinel — are present, per design §5.3), {@link #instances instances} holds
 * the named instances, and {@link #primaryInstance primaryInstance} explicitly selects
 * the primary.
 *
 * <p>
 * Named instances never inherit the top-level single-instance values: every instance is
 * converted independently and unset fields fall back to the framework
 * {@code *Settings.defaults()}.
 *
 * @author Easy Redis contributors
 */
public class EasyRedisSpec extends RedisSpec {

	/**
	 * Named instances; each key is an instance name matching {@code [a-z][a-z0-9-]*}.
	 * Reserved names ({@code default}, {@code manager}) are rejected.
	 */
	private Map<String, RedisSpec> instances;

	/**
	 * Explicit primary instance name. When {@code null}, a present {@code default}
	 * instance becomes primary; otherwise there is no primary.
	 */
	private String primaryInstance;

	/**
	 * Shared Lettuce resource settings, independent of the named instances.
	 */
	private ClientResourcesSpec clientResources = new ClientResourcesSpec();

	/**
	 * @return the named instances, or {@code null} when none are configured
	 */
	public Map<String, RedisSpec> getInstances() {
		return this.instances;
	}

	/**
	 * @param instances the named instances
	 */
	public void setInstances(Map<String, RedisSpec> instances) {
		this.instances = instances;
	}

	/**
	 * @return the explicit primary instance name, or {@code null}
	 */
	public String getPrimaryInstance() {
		return this.primaryInstance;
	}

	/**
	 * @param primaryInstance the explicit primary instance name
	 */
	public void setPrimaryInstance(String primaryInstance) {
		this.primaryInstance = primaryInstance;
	}

	/**
	 * @return shared client resource settings
	 */
	public ClientResourcesSpec getClientResources() {
		return this.clientResources;
	}

	/**
	 * @param clientResources shared client resource settings
	 */
	public void setClientResources(ClientResourcesSpec clientResources) {
		this.clientResources = clientResources;
	}

}

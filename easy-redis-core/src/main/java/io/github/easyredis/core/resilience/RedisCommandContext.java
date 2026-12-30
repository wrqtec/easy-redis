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
package io.github.easyredis.core.resilience;

/**
 * Immutable description of a Redis command presented to resilience decorators. The
 * optional business key is an application-defined correlation value, not necessarily a
 * Redis key; it is never included in {@link #toString() toString} so applications can use
 * it for fallback selection without the framework logging sensitive key material.
 *
 * @author Easy Redis contributors
 */
public final class RedisCommandContext {

	private final String instanceName;

	private final String operation;

	private final String businessKey;

	private RedisCommandContext(String instanceName, String operation, String businessKey) {
		if (instanceName == null || instanceName.isEmpty()) {
			throw new IllegalArgumentException("instanceName must not be empty");
		}
		if (operation == null || operation.isEmpty()) {
			throw new IllegalArgumentException("operation must not be empty");
		}
		this.instanceName = instanceName;
		this.operation = operation;
		this.businessKey = businessKey;
	}

	/**
	 * Describe a command without a business key.
	 * @param instanceName logical Redis instance name
	 * @param operation short operation label, such as {@code string.get}
	 * @return the command context
	 */
	public static RedisCommandContext of(String instanceName, String operation) {
		return new RedisCommandContext(instanceName, operation, null);
	}

	/**
	 * Describe a command with an application-defined fallback-selection key.
	 * @param instanceName logical Redis instance name
	 * @param operation short operation label, such as {@code string.get}
	 * @param businessKey business correlation key, may be {@code null}
	 * @return the command context
	 */
	public static RedisCommandContext of(String instanceName, String operation, String businessKey) {
		return new RedisCommandContext(instanceName, operation, businessKey);
	}

	public String getInstanceName() {
		return this.instanceName;
	}

	public String getOperation() {
		return this.operation;
	}

	/**
	 * Return the explicit business key. The built-in command path does not infer one from
	 * Redis key material, so this value is {@code null} unless the application supplies
	 * it.
	 * @return the business key, or {@code null}
	 */
	public String getBusinessKey() {
		return this.businessKey;
	}

	@Override
	public String toString() {
		return "RedisCommandContext[instance=" + this.instanceName + ", operation=" + this.operation + "]";
	}

}

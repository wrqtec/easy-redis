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
package io.github.easyredis.lock;

import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * Context handed to a {@link LockFailureHandler} when a {@code @EasyLock} invocation
 * definitively failed to acquire the lock within the wait window (design section 11.1).
 *
 * <p>
 * Instances are immutable and thread-safe; the argument array is defensively copied.
 *
 * @author Easy Redis contributors
 */
public final class LockFailureContext {

	private final String instanceName;

	private final String lockName;

	private final Method method;

	private final Object[] arguments;

	private final Object target;

	/**
	 * Create a context.
	 * @param instanceName the resolved redis instance name, never {@code null}
	 * @param lockName the evaluated lock name (the SpEL key result), never {@code null}
	 * @param method the intercepted business method, never {@code null}
	 * @param arguments the invocation arguments (copied), never {@code null}
	 * @param target the target bean, never {@code null}
	 */
	public LockFailureContext(String instanceName, String lockName, Method method, Object[] arguments, Object target) {
		if (instanceName == null || lockName == null || method == null || arguments == null || target == null) {
			throw new IllegalArgumentException("instanceName, lockName, method, arguments and target must not be null");
		}
		this.instanceName = instanceName;
		this.lockName = lockName;
		this.method = method;
		this.arguments = arguments.clone();
		this.target = target;
	}

	/**
	 * Return the resolved redis instance name.
	 * @return the instance name
	 */
	public String getInstanceName() {
		return this.instanceName;
	}

	/**
	 * Return the evaluated lock name (the result of the {@code @EasyLock} SpEL key).
	 * @return the lock name
	 */
	public String getLockName() {
		return this.lockName;
	}

	/**
	 * Return the intercepted business method.
	 * @return the method
	 */
	public Method getMethod() {
		return this.method;
	}

	/**
	 * Return a copy of the invocation arguments.
	 * @return the arguments
	 */
	public Object[] getArguments() {
		return this.arguments.clone();
	}

	/**
	 * Return the target bean.
	 * @return the target
	 */
	public Object getTarget() {
		return this.target;
	}

	@Override
	public String toString() {
		return "LockFailureContext[instance=" + this.instanceName + ", lock=" + this.lockName + ", method="
				+ this.method.getDeclaringClass().getSimpleName() + "." + this.method.getName()
				+ Arrays.toString(this.arguments) + "]";
	}

}

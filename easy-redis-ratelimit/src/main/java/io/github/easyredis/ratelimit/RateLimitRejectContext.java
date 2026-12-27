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
package io.github.easyredis.ratelimit;

import java.lang.reflect.Method;
import java.util.Arrays;

/** Immutable rejection context passed to {@link RateLimitRejectHandler}. */
public final class RateLimitRejectContext {

	private final String instanceName;

	private final String key;

	private final RateLimitDecision decision;

	private final Method method;

	private final Object[] arguments;

	private final Object target;

	public RateLimitRejectContext(String instanceName, String key, RateLimitDecision decision, Method method,
			Object[] arguments, Object target) {
		if (instanceName == null || key == null || decision == null || method == null || arguments == null
				|| target == null) {
			throw new IllegalArgumentException(
					"instanceName, key, decision, method, arguments and target are required");
		}
		this.instanceName = instanceName;
		this.key = key;
		this.decision = decision;
		this.method = method;
		this.arguments = arguments.clone();
		this.target = target;
	}

	public String getInstanceName() {
		return this.instanceName;
	}

	public String getKey() {
		return this.key;
	}

	public RateLimitDecision getDecision() {
		return this.decision;
	}

	public Method getMethod() {
		return this.method;
	}

	public Object[] getArguments() {
		return this.arguments.clone();
	}

	public Object getTarget() {
		return this.target;
	}

	@Override
	public String toString() {
		return "RateLimitRejectContext[instance=" + this.instanceName + ", method="
				+ this.method.getDeclaringClass().getSimpleName() + "." + this.method.getName()
				+ Arrays.toString(this.arguments) + "]";
	}

}

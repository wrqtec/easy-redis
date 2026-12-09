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
package io.github.easyredis.monitor;

/**
 * Access-control settings required by the opt-in monitoring console.
 */
public final class MonitorAccessSettings {

	private final String requiredRole;

	private MonitorAccessSettings(String requiredRole) {
		this.requiredRole = requiredRole;
	}

	public static MonitorAccessSettings of(String requiredRole) {
		if (requiredRole == null || requiredRole.trim().isEmpty()) {
			throw new IllegalArgumentException("monitor required role must not be blank");
		}
		return new MonitorAccessSettings(requiredRole.trim());
	}

	public String getRequiredRole() {
		return this.requiredRole;
	}

}

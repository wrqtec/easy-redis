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
package io.github.easyredis.core.admin;

/**
 * Settings of the management plane ({@code easy.redis.admin.*}). The plane is disabled by
 * default (ADR-12): management commands are physically separated from the business API
 * and only reachable through {@link EasyRedisAdminClient} when explicitly enabled.
 *
 * @author Easy Redis contributors
 */
public final class AdminSettings {

	private static final AdminSettings DISABLED = new AdminSettings(false);

	private final boolean enabled;

	private AdminSettings(boolean enabled) {
		this.enabled = enabled;
	}

	/**
	 * The default: management plane disabled.
	 * @return the shared disabled settings
	 */
	public static AdminSettings disabled() {
		return DISABLED;
	}

	/**
	 * Create settings.
	 * @param enabled whether the management plane is open
	 * @return immutable settings
	 */
	public static AdminSettings of(boolean enabled) {
		return enabled ? new AdminSettings(true) : DISABLED;
	}

	/**
	 * Whether the management plane is open.
	 * @return true when enabled
	 */
	public boolean isEnabled() {
		return this.enabled;
	}

}

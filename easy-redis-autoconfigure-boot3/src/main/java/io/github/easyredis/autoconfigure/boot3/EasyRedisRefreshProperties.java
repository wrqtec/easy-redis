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
package io.github.easyredis.autoconfigure.boot3;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for administrative parameter refresh, bound under
 * {@code easy.redis.refresh}.
 *
 * @author Easy Redis contributors
 */
@ConfigurationProperties("easy.redis.refresh")
public class EasyRedisRefreshProperties {

	/**
	 * Whether the refresh port and its Spring integration are active. Defaults to
	 * {@code true}.
	 */
	private boolean enabled = true;

	/**
	 * Return whether refresh integration is active.
	 * @return {@code true} when active
	 */
	public boolean isEnabled() {
		return this.enabled;
	}

	/**
	 * Set whether refresh integration is active.
	 * @param enabled the enabled flag
	 */
	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

}

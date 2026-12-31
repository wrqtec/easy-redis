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

import java.time.Duration;

/**
 * Binding DTO for graceful-shutdown tuning. This is a binding DTO, not the runtime model
 * — {@code null} falls back to
 * {@link io.github.easyredis.core.config.ShutdownSettings#defaults() defaults}.
 *
 * @author Easy Redis contributors
 */
public class ShutdownSpec {

	/**
	 * Maximum time admitted work is allowed to finish before force-completion; zero means
	 * no waiting at all.
	 */
	private Duration drainTimeout;

	/**
	 * @return the drain timeout, or {@code null} for the default
	 */
	public Duration getDrainTimeout() {
		return this.drainTimeout;
	}

	/**
	 * @param drainTimeout the drain timeout
	 */
	public void setDrainTimeout(Duration drainTimeout) {
		this.drainTimeout = drainTimeout;
	}

}

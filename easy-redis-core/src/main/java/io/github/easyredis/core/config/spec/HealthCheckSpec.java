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
 * Binding DTO for health-check tuning. This is a binding DTO, not the runtime model —
 * {@code null} fields fall back to
 * {@link io.github.easyredis.core.config.HealthCheckSettings#defaults() defaults}.
 *
 * @author Easy Redis contributors
 */
public class HealthCheckSpec {

	/**
	 * Maximum time one probe may take; bound natively by the Boot {@code Binder}.
	 */
	private Duration probeTimeout;

	/**
	 * How long a probe result is reused before a new probe is issued; zero disables
	 * caching.
	 */
	private Duration cacheTtl;

	/**
	 * @return the probe timeout, or {@code null} for the default
	 */
	public Duration getProbeTimeout() {
		return this.probeTimeout;
	}

	/**
	 * @param probeTimeout the probe timeout
	 */
	public void setProbeTimeout(Duration probeTimeout) {
		this.probeTimeout = probeTimeout;
	}

	/**
	 * @return the result cache TTL, or {@code null} for the default
	 */
	public Duration getCacheTtl() {
		return this.cacheTtl;
	}

	/**
	 * @param cacheTtl the result cache TTL
	 */
	public void setCacheTtl(Duration cacheTtl) {
		this.cacheTtl = cacheTtl;
	}

}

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

/**
 * Binding DTO for metrics properties. This is a binding DTO, not the runtime model —
 * {@code null} fields fall back to
 * {@link io.github.easyredis.core.config.MetricsSettings#defaults() defaults}.
 *
 * @author Easy Redis contributors
 */
public class MetricsSpec {

	/**
	 * Whether command metrics are recorded.
	 */
	private Boolean enabled;

	/**
	 * Whether command timers publish percentile histograms.
	 */
	private Boolean percentileHistogram;

	/**
	 * @return whether metrics are enabled, or {@code null} for the default
	 */
	public Boolean getEnabled() {
		return this.enabled;
	}

	/**
	 * @param enabled whether metrics are enabled
	 */
	public void setEnabled(Boolean enabled) {
		this.enabled = enabled;
	}

	/**
	 * @return whether percentile histograms are published, or {@code null} for the
	 * default
	 */
	public Boolean getPercentileHistogram() {
		return this.percentileHistogram;
	}

	/**
	 * @param percentileHistogram whether percentile histograms are published
	 */
	public void setPercentileHistogram(Boolean percentileHistogram) {
		this.percentileHistogram = percentileHistogram;
	}

}

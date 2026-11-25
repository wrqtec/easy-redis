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
 * Binding DTO for Cluster-mode properties. This is a binding DTO, not the runtime model —
 * {@code null} fields fall back to
 * {@link io.github.easyredis.core.config.ClusterSettings} defaults during conversion.
 * Only valid when the instance mode is {@code cluster}.
 *
 * @author Easy Redis contributors
 */
public class ClusterSpec {

	/**
	 * Maximum MOVED/ASK redirects followed per command.
	 */
	private Integer maxRedirects;

	/**
	 * Periodic topology refresh interval; bound natively by the Boot {@code Binder}.
	 */
	private Duration topologyRefresh;

	/**
	 * Whether adaptive (event-triggered) topology refresh is enabled.
	 */
	private Boolean adaptiveRefreshEnabled;

	/**
	 * Cross-slot policy for multi-key commands: {@code strict} or {@code auto}
	 * (case-insensitive).
	 */
	private String crossSlotPolicy;

	/**
	 * @return max redirects, or {@code null} for the default
	 */
	public Integer getMaxRedirects() {
		return this.maxRedirects;
	}

	/**
	 * @param maxRedirects max redirects
	 */
	public void setMaxRedirects(Integer maxRedirects) {
		this.maxRedirects = maxRedirects;
	}

	/**
	 * @return the topology refresh interval, or {@code null} for the default
	 */
	public Duration getTopologyRefresh() {
		return this.topologyRefresh;
	}

	/**
	 * @param topologyRefresh the topology refresh interval
	 */
	public void setTopologyRefresh(Duration topologyRefresh) {
		this.topologyRefresh = topologyRefresh;
	}

	/**
	 * @return whether adaptive refresh is enabled, or {@code null} for the default
	 */
	public Boolean getAdaptiveRefreshEnabled() {
		return this.adaptiveRefreshEnabled;
	}

	/**
	 * @param adaptiveRefreshEnabled whether adaptive refresh is enabled
	 */
	public void setAdaptiveRefreshEnabled(Boolean adaptiveRefreshEnabled) {
		this.adaptiveRefreshEnabled = adaptiveRefreshEnabled;
	}

	/**
	 * @return the cross-slot policy id, or {@code null} for strict
	 */
	public String getCrossSlotPolicy() {
		return this.crossSlotPolicy;
	}

	/**
	 * @param crossSlotPolicy the cross-slot policy id
	 */
	public void setCrossSlotPolicy(String crossSlotPolicy) {
		this.crossSlotPolicy = crossSlotPolicy;
	}

}

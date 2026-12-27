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

import java.time.Duration;

import io.github.easyredis.monitor.ClientMetricsSettings;
import io.github.easyredis.monitor.MonitorCollectionSettings;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "easy.redis.monitor")
public class EasyRedisMonitorProperties {

	private boolean enabled;

	private String requiredRole;

	private String applicationName = "";

	private String podName = "";

	private Duration collectionInterval = Duration.ofSeconds(5);

	private Duration collectionTimeout = Duration.ofSeconds(2);

	private int maxConcurrent = 2;

	private boolean critical;

	private Duration retention = Duration.ofMinutes(30);

	private int maxSeries = 512;

	private int maxPoints = 200000;

	public boolean isEnabled() {
		return this.enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public String getRequiredRole() {
		return this.requiredRole;
	}

	public void setRequiredRole(String requiredRole) {
		this.requiredRole = requiredRole;
	}

	public String getApplicationName() {
		return this.applicationName;
	}

	public void setApplicationName(String applicationName) {
		this.applicationName = applicationName;
	}

	public String getPodName() {
		return this.podName;
	}

	public void setPodName(String podName) {
		this.podName = podName;
	}

	public Duration getCollectionInterval() {
		return this.collectionInterval;
	}

	public void setCollectionInterval(Duration collectionInterval) {
		this.collectionInterval = collectionInterval;
	}

	public Duration getCollectionTimeout() {
		return this.collectionTimeout;
	}

	public void setCollectionTimeout(Duration collectionTimeout) {
		this.collectionTimeout = collectionTimeout;
	}

	public int getMaxConcurrent() {
		return this.maxConcurrent;
	}

	public void setMaxConcurrent(int maxConcurrent) {
		this.maxConcurrent = maxConcurrent;
	}

	public boolean isCritical() {
		return this.critical;
	}

	public void setCritical(boolean critical) {
		this.critical = critical;
	}

	public Duration getRetention() {
		return this.retention;
	}

	public void setRetention(Duration retention) {
		this.retention = retention;
	}

	public int getMaxSeries() {
		return this.maxSeries;
	}

	public void setMaxSeries(int maxSeries) {
		this.maxSeries = maxSeries;
	}

	public int getMaxPoints() {
		return this.maxPoints;
	}

	public void setMaxPoints(int maxPoints) {
		this.maxPoints = maxPoints;
	}

	MonitorCollectionSettings toCollectionSettings() {
		return MonitorCollectionSettings.builder()
			.interval(this.collectionInterval)
			.timeout(this.collectionTimeout)
			.maxConcurrent(this.maxConcurrent)
			.critical(this.critical)
			.build();
	}

	ClientMetricsSettings toClientMetricsSettings() {
		return ClientMetricsSettings.builder()
			.collection(toCollectionSettings())
			.retention(this.retention)
			.maxSeries(this.maxSeries)
			.maxPoints(this.maxPoints)
			.build();
	}

}

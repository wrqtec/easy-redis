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
 * Binding DTO for slow command log properties. This is a binding DTO, not the runtime
 * model — {@code null} fields fall back to
 * {@link io.github.easyredis.core.config.SlowLogSettings} defaults during conversion.
 *
 * @author Easy Redis contributors
 */
public class SlowLogSpec {

	/**
	 * Whether the slow command log is enabled.
	 */
	private Boolean enabled;

	/**
	 * Slow command threshold; bound natively by the Boot {@code Binder}.
	 */
	private Duration threshold;

	/**
	 * Sampling rate in {@code (0, 1]}.
	 */
	private Double sampleRate;

	/**
	 * Bounded dispatcher queue capacity.
	 */
	private Integer queueCapacity;

	/**
	 * Minimum interval between two logged events of the same command.
	 */
	private Duration minIntervalPerCommand;

	/**
	 * @return whether the slow log is enabled, or {@code null} for the default
	 */
	public Boolean getEnabled() {
		return this.enabled;
	}

	/**
	 * @param enabled whether the slow log is enabled
	 */
	public void setEnabled(Boolean enabled) {
		this.enabled = enabled;
	}

	/**
	 * @return the slow command threshold, or {@code null} for the default
	 */
	public Duration getThreshold() {
		return this.threshold;
	}

	/**
	 * @param threshold the slow command threshold
	 */
	public void setThreshold(Duration threshold) {
		this.threshold = threshold;
	}

	/**
	 * @return the sampling rate, or {@code null} for the default
	 */
	public Double getSampleRate() {
		return this.sampleRate;
	}

	/**
	 * @param sampleRate the sampling rate in {@code (0, 1]}
	 */
	public void setSampleRate(Double sampleRate) {
		this.sampleRate = sampleRate;
	}

	/**
	 * @return the queue capacity, or {@code null} for the default
	 */
	public Integer getQueueCapacity() {
		return this.queueCapacity;
	}

	/**
	 * @param queueCapacity the queue capacity
	 */
	public void setQueueCapacity(Integer queueCapacity) {
		this.queueCapacity = queueCapacity;
	}

	/**
	 * @return the per-command repeat interval, or {@code null} for the default
	 */
	public Duration getMinIntervalPerCommand() {
		return this.minIntervalPerCommand;
	}

	/**
	 * @param minIntervalPerCommand the per-command repeat interval
	 */
	public void setMinIntervalPerCommand(Duration minIntervalPerCommand) {
		this.minIntervalPerCommand = minIntervalPerCommand;
	}

}

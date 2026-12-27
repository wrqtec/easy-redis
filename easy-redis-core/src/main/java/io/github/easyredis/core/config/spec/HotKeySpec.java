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

/** Binding DTO for bounded hot-key sampling. @author Easy Redis contributors */
public class HotKeySpec {

	private Boolean enabled;

	private Double sampleRate;

	private Duration window;

	private Integer maxTrackedKeysPerBucket;

	private Integer topN;

	private Long minSampleCount;

	private String hmacSecret;

	/**
	 * @return whether sampling is enabled, or {@code null} for disabled default
	 */
	public Boolean getEnabled() {
		return this.enabled;
	}

	/**
	 * @param enabled whether sampling is enabled
	 */
	public void setEnabled(Boolean enabled) {
		this.enabled = enabled;
	}

	/**
	 * @return sample rate in {@code (0, 1]}
	 */
	public Double getSampleRate() {
		return this.sampleRate;
	}

	/**
	 * @param sampleRate sample rate in {@code (0, 1]}
	 */
	public void setSampleRate(Double sampleRate) {
		this.sampleRate = sampleRate;
	}

	/**
	 * @return sliding-window duration
	 */
	public Duration getWindow() {
		return this.window;
	}

	/**
	 * @param window sliding-window duration
	 */
	public void setWindow(Duration window) {
		this.window = window;
	}

	/**
	 * @return maximum distinct HMAC identities per time bucket
	 */
	public Integer getMaxTrackedKeysPerBucket() {
		return this.maxTrackedKeysPerBucket;
	}

	/**
	 * @param maxTrackedKeysPerBucket maximum distinct HMAC identities per time bucket
	 */
	public void setMaxTrackedKeysPerBucket(Integer maxTrackedKeysPerBucket) {
		this.maxTrackedKeysPerBucket = maxTrackedKeysPerBucket;
	}

	/**
	 * @return maximum snapshot entries
	 */
	public Integer getTopN() {
		return this.topN;
	}

	/**
	 * @param topN maximum snapshot entries
	 */
	public void setTopN(Integer topN) {
		this.topN = topN;
	}

	/**
	 * @return minimum samples required for a snapshot entry
	 */
	public Long getMinSampleCount() {
		return this.minSampleCount;
	}

	/**
	 * @param minSampleCount minimum samples required for a snapshot entry
	 */
	public void setMinSampleCount(Long minSampleCount) {
		this.minSampleCount = minSampleCount;
	}

	/**
	 * @return HMAC secret; callers must source it from a secret provider, never logs
	 */
	public String getHmacSecret() {
		return this.hmacSecret;
	}

	/**
	 * @param hmacSecret HMAC secret of at least 16 characters when enabled
	 */
	public void setHmacSecret(String hmacSecret) {
		this.hmacSecret = hmacSecret;
	}

}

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
package io.github.easyredis.core.hotkey;

/**
 * One approximate hot-key entry. The fingerprint is HMAC-SHA-256 of the fully prefixed
 * physical key, encoded as lower-case hexadecimal.
 *
 * @author Easy Redis contributors
 */
public final class HotKeyEntry {

	private final String hmac;

	private final long sampledCount;

	private final long estimatedCount;

	HotKeyEntry(String hmac, long sampledCount, double sampleRate) {
		this.hmac = hmac;
		this.sampledCount = sampledCount;
		this.estimatedCount = Math.round(sampledCount / sampleRate);
	}

	/**
	 * @return keyed HMAC identity, never a raw key
	 */
	public String getHmac() {
		return this.hmac;
	}

	/**
	 * @return actual sampled observations in the current window
	 */
	public long getSampledCount() {
		return this.sampledCount;
	}

	/**
	 * @return approximate command count scaled by the configured sample rate
	 */
	public long getEstimatedCount() {
		return this.estimatedCount;
	}

}

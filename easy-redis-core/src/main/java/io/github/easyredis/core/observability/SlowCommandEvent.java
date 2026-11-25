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
package io.github.easyredis.core.observability;

import java.time.Duration;
import java.time.Instant;

/**
 * One slow command event. Contains only the instance, the constant command label, the
 * client-side latency and an optional masked key pattern or fingerprint — never a
 * complete key, never a value.
 *
 * @author Easy Redis contributors
 */
public final class SlowCommandEvent {

	private final String instanceName;

	private final String command;

	private final Duration elapsed;

	private final String maskedKeyPattern;

	private final Instant timestamp;

	private SlowCommandEvent(String instanceName, String command, Duration elapsed, String maskedKeyPattern,
			Instant timestamp) {
		this.instanceName = instanceName;
		this.command = command;
		this.elapsed = elapsed;
		this.maskedKeyPattern = maskedKeyPattern;
		this.timestamp = timestamp;
	}

	/**
	 * Create an event.
	 * @param instanceName logical instance name
	 * @param command short constant command label
	 * @param elapsed client-side latency
	 * @param maskedKeyPattern masked key pattern or fingerprint, {@code null} when the
	 * operation carried no key
	 * @param timestamp when the event was recorded
	 * @return the immutable event
	 */
	public static SlowCommandEvent of(String instanceName, String command, Duration elapsed, String maskedKeyPattern,
			Instant timestamp) {
		return new SlowCommandEvent(instanceName, command, elapsed, maskedKeyPattern, timestamp);
	}

	/**
	 * @return the logical instance name
	 */
	public String getInstanceName() {
		return this.instanceName;
	}

	/**
	 * @return the short constant command label
	 */
	public String getCommand() {
		return this.command;
	}

	/**
	 * @return the client-side latency
	 */
	public Duration getElapsed() {
		return this.elapsed;
	}

	/**
	 * @return the masked key pattern or fingerprint, or {@code null}
	 */
	public String getMaskedKeyPattern() {
		return this.maskedKeyPattern;
	}

	/**
	 * @return when the event was recorded
	 */
	public Instant getTimestamp() {
		return this.timestamp;
	}

	@Override
	public String toString() {
		return "SlowCommandEvent{instance=" + this.instanceName + ", command=" + this.command + ", elapsed="
				+ this.elapsed.toMillis() + "ms, key=" + ((this.maskedKeyPattern != null) ? this.maskedKeyPattern : "-")
				+ ", at=" + this.timestamp + '}';
	}

}

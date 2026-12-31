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
package io.github.easyredis.core.metrics;

/**
 * Bounded outcome tag values for command metrics. {@link #UNKNOWN UNKNOWN} marks the
 * "failed after dispatch, result unknown, never replayed" case — a first-class
 * operational signal with its own alerting rule.
 *
 * @author Easy Redis contributors
 */
public enum CommandOutcome {

	/**
	 * The command completed with a definitive result.
	 */
	SUCCESS("success"),

	/**
	 * The command failed before dispatch or with a definitive failure.
	 */
	FAILURE("failure"),

	/**
	 * The command failed after dispatch; the result is unknown and it was not replayed.
	 */
	UNKNOWN("unknown");

	private final String tagValue;

	CommandOutcome(String tagValue) {
		this.tagValue = tagValue;
	}

	/**
	 * @return the bounded meter tag value
	 */
	public String tagValue() {
		return this.tagValue;
	}

}

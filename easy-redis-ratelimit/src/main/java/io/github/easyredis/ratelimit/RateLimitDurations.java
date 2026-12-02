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
package io.github.easyredis.ratelimit;

import java.time.Duration;
import java.util.Locale;

/** Parser for annotation duration text: integer ms/s/m/h or ISO-8601. */
public final class RateLimitDurations {

	private RateLimitDurations() {
	}

	/** Parse a positive or zero duration; rule validation rejects zero where required. */
	public static Duration parse(String text, String attributeName) {
		if (text == null) {
			throw new RateLimitUsageException(attributeName + " must not be null");
		}
		String trimmed = text.trim();
		if (trimmed.startsWith("PT") || trimmed.startsWith("-PT")) {
			try {
				return requireNonNegative(Duration.parse(trimmed), attributeName, text);
			}
			catch (java.time.format.DateTimeParseException ex) {
				throw malformed(attributeName, text, ex);
			}
		}
		String lower = trimmed.toLowerCase(Locale.ROOT);
		long multiplier;
		String digits;
		if (lower.endsWith("ms")) {
			multiplier = 1L;
			digits = lower.substring(0, lower.length() - 2);
		}
		else if (lower.endsWith("s")) {
			multiplier = 1_000L;
			digits = lower.substring(0, lower.length() - 1);
		}
		else if (lower.endsWith("m")) {
			multiplier = 60_000L;
			digits = lower.substring(0, lower.length() - 1);
		}
		else if (lower.endsWith("h")) {
			multiplier = 3_600_000L;
			digits = lower.substring(0, lower.length() - 1);
		}
		else {
			throw malformed(attributeName, text, null);
		}
		try {
			long value = Long.parseLong(digits);
			if (value < 0) {
				throw new RateLimitUsageException(attributeName + " must not be negative");
			}
			return Duration.ofMillis(Math.multiplyExact(value, multiplier));
		}
		catch (NumberFormatException | ArithmeticException ex) {
			throw malformed(attributeName, text, ex);
		}
	}

	private static Duration requireNonNegative(Duration duration, String attributeName, String text) {
		if (duration.isNegative()) {
			throw new RateLimitUsageException(attributeName + " value '" + text + "' must not be negative");
		}
		return duration;
	}

	private static RateLimitUsageException malformed(String attributeName, String text, Throwable cause) {
		return new RateLimitUsageException(attributeName + " value '" + text
				+ "' is invalid; use <number><unit> (ms/s/m/h) or an ISO-8601 duration", cause);
	}

}

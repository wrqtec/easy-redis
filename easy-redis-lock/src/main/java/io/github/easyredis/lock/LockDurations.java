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
package io.github.easyredis.lock;

import java.time.Duration;

/**
 * Parser for the duration text format used by annotation attributes ({@link EasyLock}
 * annotations cannot carry {@code Duration} constants, see the unified annotation
 * contract in design section 11).
 *
 * <p>
 * Accepted forms: a non-negative integer with a case-insensitive unit suffix ({@code ms},
 * {@code s}, {@code m}, {@code h}), or an ISO-8601 duration ({@code PT...}) as accepted
 * by {@link Duration#parse(CharSequence) parse}. A bare number without a unit is rejected
 * to avoid unit ambiguity.
 *
 * @author Easy Redis contributors
 */
public final class LockDurations {

	private LockDurations() {
	}

	/**
	 * Parse a duration text.
	 * @param text the text, never {@code null}
	 * @param attributeName the annotation attribute name used in error messages
	 * @return the parsed duration, never negative
	 * @throws IllegalArgumentException when the text is malformed or negative
	 */
	public static Duration parse(String text, String attributeName) {
		if (text == null) {
			throw new IllegalArgumentException(attributeName + " must not be null");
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
		String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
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
		if (digits.isEmpty()) {
			throw malformed(attributeName, text, null);
		}
		final long value;
		try {
			value = Long.parseLong(digits);
		}
		catch (NumberFormatException ex) {
			throw malformed(attributeName, text, ex);
		}
		if (value < 0 || value > Long.MAX_VALUE / multiplier) {
			throw new IllegalArgumentException(
					attributeName + " value '" + text + "' is out of range; use a non-negative duration");
		}
		return Duration.ofMillis(value * multiplier);
	}

	private static Duration requireNonNegative(Duration duration, String attributeName, String text) {
		if (duration.isNegative()) {
			throw new IllegalArgumentException(attributeName + " value '" + text + "' must not be negative");
		}
		return duration;
	}

	private static IllegalArgumentException malformed(String attributeName, String text, Throwable cause) {
		IllegalArgumentException ex = new IllegalArgumentException(attributeName + " value '" + text
				+ "' is not a valid duration; use <number><unit> with unit ms/s/m/h (for example \"500ms\", \"3s\") "
				+ "or an ISO-8601 duration like \"PT3S\"");
		if (cause != null) {
			ex.initCause(cause);
		}
		return ex;
	}

}

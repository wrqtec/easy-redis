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
package io.github.easyredis.core.support;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Parsing and formatting of human-friendly duration strings used in configuration and
 * annotations. Supported forms: {@code "250ms"}, {@code "2s"}, {@code "30s"},
 * {@code "5m"}, {@code "1h"}, {@code "1d"}, a bare ISO-8601 {@code "PT…"} string, or a
 * plain number meaning milliseconds (aligned with Spring Boot's relaxed binding).
 *
 * @author Easy Redis contributors
 */
public final class Durations {

	private static final Pattern SIMPLE = Pattern.compile("^([+-]?\\d+(?:\\.\\d+)?)(ns|us|ms|s|m|h|d)?$",
			Pattern.CASE_INSENSITIVE);

	private Durations() {
	}

	/**
	 * Parse a duration string. A plain number is interpreted as milliseconds.
	 * @param value the configured value
	 * @return the parsed duration
	 * @throws EasyRedisConfigurationException with
	 * {@link EasyRedisErrorCode#CFG_INVALID_DURATION CFG_INVALID_DURATION} when the value
	 * cannot be parsed
	 */
	public static Duration parse(String value) {
		if (value == null || value.trim().isEmpty()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_DURATION,
					"Duration must not be blank");
		}
		String trimmed = value.trim();
		Matcher matcher = SIMPLE.matcher(trimmed);
		if (!matcher.matches()) {
			return parseIso(trimmed);
		}
		try {
			double amount = Double.parseDouble(matcher.group(1));
			String unit = (matcher.group(2) != null) ? matcher.group(2).toLowerCase(Locale.ROOT) : "ms";
			return ofUnit(amount, unit, trimmed);
		}
		catch (NumberFormatException ex) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_DURATION,
					"Duration '" + trimmed + "' is not a valid number", ex);
		}
	}

	private static Duration parseIso(String value) {
		try {
			return Duration.parse(value.toUpperCase(Locale.ROOT));
		}
		catch (Exception ex) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_DURATION,
					"Duration '" + value + "' must use a unit suffix (ms, s, m, h, d), a plain millisecond number "
							+ "or ISO-8601 form (e.g. PT2S)",
					ex);
		}
	}

	private static Duration ofUnit(double amount, String unit, String original) {
		double nanos;
		switch (unit) {
			case "ns":
				nanos = amount;
				break;
			case "us":
				nanos = amount * 1_000d;
				break;
			case "ms":
				nanos = amount * 1_000_000d;
				break;
			case "s":
				nanos = amount * 1_000_000_000d;
				break;
			case "m":
				nanos = amount * 60_000_000_000d;
				break;
			case "h":
				nanos = amount * 3_600_000_000_000d;
				break;
			case "d":
				nanos = amount * 86_400_000_000_000d;
				break;
			default:
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_DURATION,
						"Duration '" + original + "' uses unknown unit '" + unit + "'");
		}
		if (nanos > Long.MAX_VALUE || nanos < Long.MIN_VALUE) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_DURATION,
					"Duration '" + original + "' overflows the supported range");
		}
		return Duration.ofNanos(Math.round(nanos));
	}

	/**
	 * Format a duration in the most natural unit for logs and configuration dumps.
	 * @param duration the duration
	 * @return a human-readable string, e.g. {@code "2s"} or {@code "250ms"}
	 */
	public static String format(Duration duration) {
		if (duration == null) {
			return "null";
		}
		long nanos = duration.toNanos();
		if (nanos % 86_400_000_000_000L == 0) {
			return (nanos / 86_400_000_000_000L) + "d";
		}
		if (nanos % 3_600_000_000_000L == 0) {
			return (nanos / 3_600_000_000_000L) + "h";
		}
		if (nanos % 60_000_000_000L == 0) {
			return (nanos / 60_000_000_000L) + "m";
		}
		if (nanos % 1_000_000_000L == 0) {
			return (nanos / 1_000_000_000L) + "s";
		}
		if (nanos % 1_000_000L == 0) {
			return (nanos / 1_000_000L) + "ms";
		}
		return duration.toString();
	}

}

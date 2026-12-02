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

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;

/** Exact integer arithmetic shared by reply decoding and deterministic model tests. */
final class RateLimitMath {

	static final long SCALE = 1_000_000L;

	static final long MAX_EXACT = 9_007_199_254_740_991L;

	private static final BigInteger BI_SCALE = BigInteger.valueOf(SCALE);

	private RateLimitMath() {
	}

	static long durationMicros(Duration duration, String name) {
		if (duration == null || duration.isZero() || duration.isNegative()) {
			throw new RateLimitUsageException(name + " must be a positive duration");
		}
		if (duration.getNano() % 1_000 != 0) {
			throw new RateLimitUsageException(name + " must use whole microseconds");
		}
		BigInteger value = BigInteger.valueOf(duration.getSeconds())
			.multiply(BigInteger.valueOf(1_000_000L))
			.add(BigInteger.valueOf(duration.getNano() / 1_000));
		try {
			long result = value.longValueExact();
			if (result <= 0 || result > MAX_EXACT) {
				throw new RateLimitUsageException(name + " must be between one microsecond and 2^53-1");
			}
			return result;
		}
		catch (ArithmeticException ex) {
			throw new RateLimitUsageException(name + " exceeds signed 64-bit microseconds", ex);
		}
	}

	static long units(long value, String name) {
		if (value <= 0) {
			throw new RateLimitUsageException(name + " must be positive");
		}
		try {
			long result = Math.multiplyExact(value, SCALE);
			if (result > MAX_EXACT) {
				throw new RateLimitUsageException(name + " exceeds Lua's exact-integer range at scale 1000000");
			}
			return result;
		}
		catch (ArithmeticException ex) {
			throw new RateLimitUsageException(name + " exceeds the fixed-point range", ex);
		}
	}

	static long timeUntil(long targetUnits, long remainingUnits, long remainder, long rateUnits, long periodMicros) {
		if (targetUnits <= remainingUnits) {
			return 0L;
		}
		BigInteger numerator = BigInteger.valueOf(targetUnits - remainingUnits)
			.multiply(BigInteger.valueOf(periodMicros))
			.subtract(BigInteger.valueOf(remainder));
		BigInteger[] divided = numerator.divideAndRemainder(BigInteger.valueOf(rateUnits));
		BigInteger result = divided[0];
		if (divided[1].signum() > 0) {
			result = result.add(BigInteger.ONE);
		}
		try {
			return result.longValueExact();
		}
		catch (ArithmeticException ex) {
			throw new RateLimitUsageException("rate-limit recovery time exceeds signed 64-bit microseconds", ex);
		}
	}

	static Duration durationOfMicros(long micros) {
		return Duration.ofSeconds(micros / 1_000_000L, (micros % 1_000_000L) * 1_000L);
	}

	static Instant instantAfter(long nowMicros, long deltaMicros) {
		try {
			long target = Math.addExact(nowMicros, deltaMicros);
			return Instant.ofEpochSecond(Math.floorDiv(target, 1_000_000L), Math.floorMod(target, 1_000_000L) * 1_000L);
		}
		catch (ArithmeticException ex) {
			throw new RateLimitUsageException("rate-limit reset instant exceeds signed 64-bit microseconds", ex);
		}
	}

	static long stateTtlMillis(long periodMicros, long capacityUnits, long rateUnits, Duration maxIdle) {
		long idleMillis;
		try {
			idleMillis = maxIdle.toMillis();
		}
		catch (ArithmeticException ex) {
			throw new RateLimitUsageException("maxIdleTime is too large", ex);
		}
		BigInteger fullRecovery = BigInteger.valueOf(capacityUnits)
			.multiply(BigInteger.valueOf(periodMicros))
			.add(BigInteger.valueOf(rateUnits).subtract(BigInteger.ONE))
			.divide(BigInteger.valueOf(rateUnits));
		BigInteger ttlMicros = fullRecovery.max(BigInteger.valueOf(periodMicros))
			.max(BigInteger.valueOf(idleMillis).multiply(BigInteger.valueOf(1_000L)))
			.add(BI_SCALE);
		try {
			long result = ttlMicros.divide(BigInteger.valueOf(1_000L)).longValueExact();
			if (result > MAX_EXACT) {
				throw new RateLimitUsageException("rate-limit state TTL exceeds Lua's exact-integer range");
			}
			return result;
		}
		catch (ArithmeticException ex) {
			throw new RateLimitUsageException("rate-limit state TTL exceeds signed 64-bit milliseconds", ex);
		}
	}

}

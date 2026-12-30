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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;

/**
 * Immutable algorithm parameters. Changing any parameter, or explicitly changing
 * {@link #getGeneration() getGeneration}, selects a fresh server-side state key; old
 * state expires by TTL and is never interpreted under new arithmetic.
 */
public final class RateLimitRule {

	private final RateLimitAlgorithm algorithm;

	private final long capacity;

	private final long refillRate;

	private final Duration per;

	private final long cost;

	private final String generation;

	private final long periodMicros;

	private final long capacityUnits;

	private final long rateUnits;

	private final long costUnits;

	private final String signature;

	private RateLimitRule(RateLimitAlgorithm algorithm, long capacity, long refillRate, Duration per, long cost,
			String generation) {
		if (algorithm == null) {
			throw new RateLimitUsageException("algorithm must not be null");
		}
		if (generation == null || generation.trim().isEmpty()) {
			throw new RateLimitUsageException("generation must not be blank");
		}
		this.algorithm = algorithm;
		this.capacity = capacity;
		this.refillRate = refillRate;
		this.per = per;
		this.cost = cost;
		this.generation = generation.trim();
		this.periodMicros = RateLimitMath.durationMicros(per, "per");
		this.capacityUnits = RateLimitMath.units(capacity, "capacity");
		this.rateUnits = RateLimitMath.units(refillRate, "rate");
		this.costUnits = RateLimitMath.units(cost, "cost");
		if (cost > capacity) {
			throw new RateLimitUsageException("cost must not exceed capacity");
		}
		try {
			long refillProduct = Math.multiplyExact(this.periodMicros, Math.addExact(this.rateUnits, 1L));
			if (refillProduct > RateLimitMath.MAX_EXACT) {
				throw new RateLimitUsageException("rate and per exceed Lua exact-integer multiplication bounds");
			}
		}
		catch (ArithmeticException ex) {
			throw new RateLimitUsageException("rate and per exceed exact refill multiplication bounds", ex);
		}
		this.signature = algorithm.name() + "|" + this.generation.length() + ":" + this.generation + "|" + capacity
				+ "|" + refillRate + "|" + this.periodMicros + "|" + cost;
	}

	/** Create an initially full fixed-point token bucket. */
	public static RateLimitRule tokenBucket(long capacity, long refillRate, Duration per) {
		return new RateLimitRule(RateLimitAlgorithm.TOKEN_BUCKET, capacity, refillRate, per, 1L, "0");
	}

	/** Create an exact sliding-window log with the given capacity and window. */
	public static RateLimitRule slidingWindow(long capacity, Duration window) {
		return new RateLimitRule(RateLimitAlgorithm.SLIDING_WINDOW_LOG, capacity, capacity, window, 1L, "0");
	}

	/** Return an equivalent rule with a positive per-invocation cost. */
	public RateLimitRule withCost(long value) {
		return new RateLimitRule(this.algorithm, this.capacity, this.refillRate, this.per, value, this.generation);
	}

	/** Return an equivalent rule with an explicit external parameter generation. */
	public RateLimitRule withGeneration(String value) {
		return new RateLimitRule(this.algorithm, this.capacity, this.refillRate, this.per, this.cost, value);
	}

	/**
	 * @return algorithm
	 */
	public RateLimitAlgorithm getAlgorithm() {
		return this.algorithm;
	}

	/**
	 * @return bucket burst capacity or sliding-window permit capacity
	 */
	public long getCapacity() {
		return this.capacity;
	}

	/**
	 * @return token refill rate; equal to capacity for a sliding-window rule
	 */
	public long getRefillRate() {
		return this.refillRate;
	}

	/**
	 * @return refill period or exact sliding-window width
	 */
	public Duration getPer() {
		return this.per;
	}

	/**
	 * @return permits consumed per invocation
	 */
	public long getCost() {
		return this.cost;
	}

	/**
	 * @return caller-controlled generation, default {@code 0}
	 */
	public String getGeneration() {
		return this.generation;
	}

	long periodMicros() {
		return this.periodMicros;
	}

	long capacityUnits() {
		return this.capacityUnits;
	}

	long rateUnits() {
		return this.rateUnits;
	}

	long costUnits() {
		return this.costUnits;
	}

	String signature() {
		return this.signature;
	}

	String stateKey(String key) {
		return key + ":easyredis:rate:" + sha256(this.signature).substring(0, 24);
	}

	long stateTtlMillis(RateLimitSettings settings) {
		return RateLimitMath.stateTtlMillis(this.periodMicros, this.capacityUnits, this.rateUnits,
				settings.getMaxIdleTime());
	}

	private static String sha256(String value) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
			StringBuilder out = new StringBuilder(hash.length * 2);
			for (byte b : hash) {
				out.append(Character.forDigit((b >> 4) & 0xF, 16));
				out.append(Character.forDigit(b & 0xF, 16));
			}
			return out.toString();
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available on this JVM", ex);
		}
	}

}

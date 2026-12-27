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
import java.time.Instant;

/** Immutable result of one atomic rate-limit acquisition. */
public final class RateLimitDecision {

	private final boolean allowed;

	private final long remaining;

	private final Duration retryAfter;

	private final Instant resetAt;

	private final RateLimitAlgorithm algorithm;

	RateLimitDecision(boolean allowed, long remaining, Duration retryAfter, Instant resetAt,
			RateLimitAlgorithm algorithm) {
		this.allowed = allowed;
		this.remaining = remaining;
		this.retryAfter = retryAfter;
		this.resetAt = resetAt;
		this.algorithm = algorithm;
	}

	/**
	 * @return whether the requested cost was atomically admitted
	 */
	public boolean isAllowed() {
		return this.allowed;
	}

	/**
	 * @return whole permits remaining after this decision, never negative
	 */
	public long getRemaining() {
		return this.remaining;
	}

	/**
	 * @return zero when allowed; otherwise the exact modelled delay until enough permits
	 */
	public Duration getRetryAfter() {
		return this.retryAfter;
	}

	/**
	 * @return Redis-clock instant when the current state resets to full capacity
	 */
	public Instant getResetAt() {
		return this.resetAt;
	}

	/**
	 * @return the algorithm that produced this decision
	 */
	public RateLimitAlgorithm getAlgorithm() {
		return this.algorithm;
	}

	@Override
	public String toString() {
		return "RateLimitDecision[allowed=" + this.allowed + ", remaining=" + this.remaining + ", retryAfter="
				+ this.retryAfter + ", resetAt=" + this.resetAt + ", algorithm=" + this.algorithm + "]";
	}

}

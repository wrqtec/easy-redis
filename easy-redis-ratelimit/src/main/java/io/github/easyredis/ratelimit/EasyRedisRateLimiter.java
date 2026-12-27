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

/** Programmatic Redis-backed rate limiter. */
public interface EasyRedisRateLimiter extends AutoCloseable {

	/**
	 * Atomically attempt to consume the rule cost. A rejected request is a normal
	 * decision; Redis errors and unknown outcomes are exceptions and are never silently
	 * admitted.
	 * @param key non-blank logical key; one single Redis key is used per generation
	 * @param rule immutable algorithm parameters
	 * @return the server-side decision
	 */
	RateLimitDecision tryAcquire(String key, RateLimitRule rule);

	/**
	 * Stop accepting work and close the component work scope; does not close the client.
	 */
	@Override
	void close();

	/**
	 * @return the client instance name
	 */
	String getInstanceName();

}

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

/** Operational notifications; implementations must be thread-safe and non-blocking. */
public interface RateLimitEventListener {

	/** Called after a definitive rejection. */
	default void onRejected(String key, RateLimitDecision decision) {
	}

	/**
	 * Called before a Redis/script failure is propagated to programmatic or AOP policy.
	 */
	default void onFailure(String key, RateLimitRule rule, RuntimeException cause) {
	}

	/** Called when AOP fail-open admits business logic without a server decision. */
	default void onFailOpen(String key, RateLimitRule rule, RuntimeException cause) {
	}

	/**
	 * Called when Redis TIME is behind previously stored state; elapsed is clamped to
	 * zero.
	 */
	default void onClockRollback(String key, RateLimitRule rule, long previousMicros, long currentMicros) {
	}

	/**
	 * @return a no-op listener
	 */
	static RateLimitEventListener noop() {
		return NoopHolder.INSTANCE;
	}

	/** Lazy no-op singleton. */
	final class NoopHolder {

		private static final RateLimitEventListener INSTANCE = new RateLimitEventListener() {
		};

		private NoopHolder() {
		}

	}

}

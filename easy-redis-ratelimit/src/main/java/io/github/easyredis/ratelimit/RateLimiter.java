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

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Redis-scoped rate limiting on a Spring bean method. The Boot2/Boot3 aspect runs at
 * default order {@code -400}, outside {@code @EasyLock (-300)}, idempotency, cache and
 * user transactions. Self-invocation bypasses the proxy. A definitive rejection invokes
 * {@link RateLimitRejectHandler}; {@link #failurePolicy() failurePolicy} applies only to
 * operational Redis/script failures, never to a valid rejection decision.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimiter {

	/**
	 * SpEL evaluating to a non-blank String; supports #p0/#a0, parameter names, #method,
	 * #target and @bean.
	 */
	String key();

	/**
	 * @return token burst capacity, or exact sliding-window capacity
	 */
	long capacity();

	/**
	 * @return tokens refilled per {@link #per() per}; ignored by sliding-window rules
	 */
	long rate() default 1L;

	/**
	 * @return refill period or sliding-window width in ms/s/m/h or ISO-8601 text
	 */
	String per() default "1s";

	/**
	 * @return positive permits consumed per invocation; must not exceed capacity
	 */
	long cost() default 1L;

	/**
	 * @return external parameter generation; changing it starts fresh state
	 */
	String generation() default "0";

	/**
	 * @return token bucket by default, or exact ZSET sliding-window log
	 */
	RateLimitAlgorithm algorithm() default RateLimitAlgorithm.TOKEN_BUCKET;

	/**
	 * Empty resolves Primary; only explicit "default" selects the real default instance.
	 */
	String instance() default "";

	/** Operational failure behavior; defaults to fail closed. */
	RateLimitFailurePolicy failurePolicy() default RateLimitFailurePolicy.FAIL_CLOSED;

}

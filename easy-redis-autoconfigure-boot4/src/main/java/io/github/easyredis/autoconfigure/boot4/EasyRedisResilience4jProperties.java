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
package io.github.easyredis.autoconfigure.boot4;

import java.time.Duration;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;

import io.github.easyredis.core.resilience.RedisFailurePolicy;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Optional Resilience4j command-path settings. Integration is disabled by default and
 * fail-closed is the safe failure policy; enabling fail-open requires an explicit
 * business {@code RedisFallbackHandler} bean.
 *
 * @author Easy Redis contributors
 */
@ConfigurationProperties("easy.redis.resilience4j")
public class EasyRedisResilience4jProperties {

	private boolean enabled;

	private RedisFailurePolicy failurePolicy = RedisFailurePolicy.FAIL_CLOSED;

	private SlidingWindowType slidingWindowType = SlidingWindowType.COUNT_BASED;

	private int slidingWindowSize = 100;

	private int minimumNumberOfCalls = 100;

	private float failureRateThreshold = 50.0f;

	private Duration waitDurationInOpenState = Duration.ofSeconds(60);

	private int permittedNumberOfCallsInHalfOpenState = 10;

	private boolean automaticTransitionFromOpenToHalfOpenEnabled;

	public boolean isEnabled() {
		return this.enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public RedisFailurePolicy getFailurePolicy() {
		return this.failurePolicy;
	}

	public void setFailurePolicy(RedisFailurePolicy failurePolicy) {
		this.failurePolicy = failurePolicy;
	}

	public SlidingWindowType getSlidingWindowType() {
		return this.slidingWindowType;
	}

	public void setSlidingWindowType(SlidingWindowType slidingWindowType) {
		this.slidingWindowType = slidingWindowType;
	}

	public int getSlidingWindowSize() {
		return this.slidingWindowSize;
	}

	public void setSlidingWindowSize(int slidingWindowSize) {
		this.slidingWindowSize = slidingWindowSize;
	}

	public int getMinimumNumberOfCalls() {
		return this.minimumNumberOfCalls;
	}

	public void setMinimumNumberOfCalls(int minimumNumberOfCalls) {
		this.minimumNumberOfCalls = minimumNumberOfCalls;
	}

	public float getFailureRateThreshold() {
		return this.failureRateThreshold;
	}

	public void setFailureRateThreshold(float failureRateThreshold) {
		this.failureRateThreshold = failureRateThreshold;
	}

	public Duration getWaitDurationInOpenState() {
		return this.waitDurationInOpenState;
	}

	public void setWaitDurationInOpenState(Duration waitDurationInOpenState) {
		this.waitDurationInOpenState = waitDurationInOpenState;
	}

	public int getPermittedNumberOfCallsInHalfOpenState() {
		return this.permittedNumberOfCallsInHalfOpenState;
	}

	public void setPermittedNumberOfCallsInHalfOpenState(int permittedNumberOfCallsInHalfOpenState) {
		this.permittedNumberOfCallsInHalfOpenState = permittedNumberOfCallsInHalfOpenState;
	}

	public boolean isAutomaticTransitionFromOpenToHalfOpenEnabled() {
		return this.automaticTransitionFromOpenToHalfOpenEnabled;
	}

	public void setAutomaticTransitionFromOpenToHalfOpenEnabled(boolean automaticTransition) {
		this.automaticTransitionFromOpenToHalfOpenEnabled = automaticTransition;
	}

}

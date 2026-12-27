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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.github.easyredis.ratelimit.RateLimitTestSupport.Server;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ER-210/212 deterministic token-bucket, exact-window, failure and concurrency contracts.
 */
class DefaultEasyRedisRateLimiterTests {

	@Test
	void tokenBucketStartsFullSupportsBurstAndReportsRetryAndReset() {
		Server server = new Server();
		EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(server.client());
		RateLimitRule rule = RateLimitRule.tokenBucket(3, 1, Duration.ofSeconds(1));
		assertThat(limiter.tryAcquire("burst", rule).getRemaining()).isEqualTo(2);
		assertThat(limiter.tryAcquire("burst", rule).getRemaining()).isEqualTo(1);
		assertThat(limiter.tryAcquire("burst", rule).getRemaining()).isZero();
		RateLimitDecision denied = limiter.tryAcquire("burst", rule);
		assertThat(denied.isAllowed()).isFalse();
		assertThat(denied.getRetryAfter()).isEqualTo(Duration.ofSeconds(1));
		assertThat(denied.getResetAt()).isEqualTo(Instant.ofEpochSecond(1_700_000_003L));
		server.advanceMicros(1_000_000L);
		assertThat(limiter.tryAcquire("burst", rule).isAllowed()).isTrue();
		assertThat(server.metrics().rejected()).isEqualTo(1);
	}

	@Test
	void fractionalRefillRemainderIsNotLostAcrossRequests() {
		Server server = new Server();
		EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(server.client());
		RateLimitRule rule = RateLimitRule.tokenBucket(10, 3, Duration.ofSeconds(1));
		for (int i = 0; i < 10; i++) {
			limiter.tryAcquire("fraction", rule);
		}
		for (int i = 0; i < 3; i++) {
			server.advanceMicros(100_000L);
			assertThat(limiter.tryAcquire("fraction", rule).isAllowed()).isFalse();
		}
		server.advanceMicros(100_000L);
		assertThat(limiter.tryAcquire("fraction", rule).isAllowed()).isTrue();
	}

	@Test
	void clockRollbackClampsRefillAndEmitsMetricWithoutMovingStoredTimeBack() {
		Server server = new Server();
		EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(server.client());
		RateLimitRule rule = RateLimitRule.tokenBucket(2, 1, Duration.ofSeconds(1));
		limiter.tryAcquire("clock", rule);
		limiter.tryAcquire("clock", rule);
		server.advanceMicros(1_000_000L);
		assertThat(limiter.tryAcquire("clock", rule).isAllowed()).isTrue();
		long current = 1_700_000_001_000_000L;
		server.setNowMicros(current - 500_000L);
		RateLimitDecision rollback = limiter.tryAcquire("clock", rule);
		assertThat(rollback.isAllowed()).isFalse();
		assertThat(rollback.getRetryAfter()).isEqualTo(Duration.ofMillis(1_500));
		assertThat(rollback.getResetAt()).isEqualTo(Instant.ofEpochSecond(1_700_000_003L));
		assertThat(server.metrics().rollbacks()).isEqualTo(1);
		server.setNowMicros(current + 500_000L);
		assertThat(limiter.tryAcquire("clock", rule).isAllowed()).isFalse();
		server.setNowMicros(current + 1_000_000L);
		assertThat(limiter.tryAcquire("clock", rule).isAllowed()).isTrue();
	}

	@Test
	void parameterAndExternalGenerationChangesUseFreshStateAndOneSameSlotKey() {
		Server server = new Server();
		EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(server.client());
		RateLimitRule original = RateLimitRule.tokenBucket(1, 1, Duration.ofSeconds(1));
		assertThat(limiter.tryAcquire("tenant:{42}", original).isAllowed()).isTrue();
		assertThat(limiter.tryAcquire("tenant:{42}", original).isAllowed()).isFalse();
		assertThat(limiter.tryAcquire("tenant:{42}", original.withCost(1).withGeneration("next")).isAllowed()).isTrue();
		assertThat(
				limiter.tryAcquire("tenant:{42}", RateLimitRule.tokenBucket(2, 1, Duration.ofSeconds(1))).isAllowed())
			.isTrue();
		assertThat(original.stateKey("tenant:{42}"))
			.isNotEqualTo(original.withGeneration("next").stateKey("tenant:{42}"));
		assertThat(io.lettuce.core.cluster.SlotHash.getSlot(original.stateKey("tenant:{42}"))).isEqualTo(
				io.lettuce.core.cluster.SlotHash.getSlot(original.withGeneration("next").stateKey("tenant:{42}")));
	}

	@Test
	void highConcurrencyConsumesExactlyCapacityWithoutOvershoot() throws Exception {
		Server server = new Server();
		EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(server.client());
		RateLimitRule rule = RateLimitRule.tokenBucket(100, 1, Duration.ofSeconds(1));
		ExecutorService pool = Executors.newFixedThreadPool(12);
		try {
			List<Callable<Boolean>> tasks = new ArrayList<>();
			for (int i = 0; i < 250; i++) {
				tasks.add(() -> limiter.tryAcquire("concurrent", rule).isAllowed());
			}
			int allowed = 0;
			for (Future<Boolean> result : pool.invokeAll(tasks)) {
				if (result.get()) {
					allowed++;
				}
			}
			assertThat(allowed).isEqualTo(100);
			assertThat(server.metrics().rejected()).isEqualTo(150);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void slidingWindowIsExactAtBoundaryAndForCost() {
		Server server = new Server();
		EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(server.client());
		RateLimitRule rule = RateLimitRule.slidingWindow(3, Duration.ofSeconds(1));
		assertThat(limiter.tryAcquire("window", rule).getRemaining()).isEqualTo(2);
		assertThat(limiter.tryAcquire("window", rule).getRemaining()).isEqualTo(1);
		server.advanceMicros(400_000L);
		assertThat(limiter.tryAcquire("window", rule).isAllowed()).isTrue();
		RateLimitDecision denied = limiter.tryAcquire("window", rule);
		assertThat(denied.isAllowed()).isFalse();
		assertThat(denied.getRetryAfter()).isEqualTo(Duration.ofMillis(600));
		server.advanceMicros(600_000L);
		assertThat(limiter.tryAcquire("window", rule).isAllowed()).isTrue();
	}

	@Test
	void slidingWindowBudgetAndRedisFailuresNeverSilentlyPass() {
		Server server = new Server();
		EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(server.client(),
				RateLimitSettings.builder().maxWindowEntries(2).build());
		assertThatThrownBy(
				() -> limiter.tryAcquire("budget", RateLimitRule.slidingWindow(3, Duration.ofSeconds(1)).withCost(3)))
			.isInstanceOf(EasyRedisRateLimitException.class)
			.hasMessageContaining("ER-RATE-005");
		server.failNext();
		assertThatThrownBy(() -> limiter.tryAcquire("failure", RateLimitRule.slidingWindow(1, Duration.ofSeconds(1))))
			.hasMessageContaining("simulated Redis failure");
		assertThat(server.metrics().failures()).isEqualTo(2);
	}

	@Test
	void registersOnlyTwoReviewedScriptsAndCloseRejectsNewWork() {
		Server server = new Server();
		EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(server.client());
		assertThat(server.registeredScripts()).containsExactly(RateLimitScripts.TOKEN_BUCKET_SCRIPT,
				RateLimitScripts.SLIDING_WINDOW_SCRIPT);
		limiter.close();
		assertThat(server.scopeClosed()).isTrue();
		assertThatThrownBy(() -> limiter.tryAcquire("closed", RateLimitRule.tokenBucket(1, 1, Duration.ofSeconds(1))))
			.hasMessageContaining("ER-RATE-003");
	}

}

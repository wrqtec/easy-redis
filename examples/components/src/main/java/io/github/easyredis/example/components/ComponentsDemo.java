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
package io.github.easyredis.example.components;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

import io.github.easyredis.bloom.BloomFilter;
import io.github.easyredis.bloom.BloomFilterSettings;
import io.github.easyredis.bloom.BloomFilters;
import io.github.easyredis.cache.CacheGetResult;
import io.github.easyredis.cache.CacheKeyEncoder;
import io.github.easyredis.cache.CacheLoadResult;
import io.github.easyredis.cache.MultiLevelCache;
import io.github.easyredis.cache.MultiLevelCaches;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.idempotency.IdempotencyClaim;
import io.github.easyredis.idempotency.IdempotencyCompletion;
import io.github.easyredis.idempotency.IdempotencyFingerprint;
import io.github.easyredis.idempotency.IdempotencyRequest;
import io.github.easyredis.idempotency.IdempotencyResult;
import io.github.easyredis.idempotency.IdempotencyStore;
import io.github.easyredis.idempotency.IdempotencyStores;
import io.github.easyredis.lock.EasyRedisLock;
import io.github.easyredis.lock.EasyRedisLocks;
import io.github.easyredis.lock.LockHandle;
import io.github.easyredis.ratelimit.EasyRedisRateLimiter;
import io.github.easyredis.ratelimit.EasyRedisRateLimiters;
import io.github.easyredis.ratelimit.RateLimitDecision;
import io.github.easyredis.ratelimit.RateLimitRule;
import io.github.easyredis.serializer.jackson.JacksonEasyRedisSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Exercises the component APIs against the auto-configured standalone client. This is a
 * wiring and API example, not a Redis Cluster, Sentinel or TLS certification.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.components.demo.enabled", matchIfMissing = true)
public class ComponentsDemo implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(ComponentsDemo.class);

	private final EasyRedisClient client;

	private volatile ComponentsResult lastResult;

	public ComponentsDemo(EasyRedisClient client) {
		this.client = client;
	}

	@Override
	public void run(ApplicationArguments args) {
		String runId = UUID.randomUUID().toString();
		ComponentsResult result;
		try (EasyRedisLock locks = EasyRedisLocks.create(this.client);
				EasyRedisRateLimiter rateLimiter = EasyRedisRateLimiters.create(this.client);
				IdempotencyStore idempotency = IdempotencyStores.create(this.client);
				BloomFilter bloom = BloomFilters.open(this.client, "example:components:bloom:" + runId,
						BloomFilterSettings.of(1_000, 0.01));
				MultiLevelCache<String, String> cache = MultiLevelCaches
					.<String, String>builder(this.client, "example-components-" + runId,
							(key) -> CacheLoadResult.of("loaded:" + key))
					.serializer(JacksonEasyRedisSerializer.builder().build())
					.keyEncoder(CacheKeyEncoder.stringKeys())
					.valueType(String.class)
					.build()) {
			try (LockHandle handle = locks.tryAcquire("example:components:lock:" + runId, Duration.ofSeconds(2))
				.orElseThrow(() -> new IllegalStateException("The example lock was not acquired"))) {
				log.info("lock demo: acquired '{}' with fencing token {}", handle.getLockName(),
						handle.getFencingToken());
			}

			RateLimitRule rule = RateLimitRule.tokenBucket(2, 1, Duration.ofMinutes(1)).withGeneration("v1");
			RateLimitDecision first = rateLimiter.tryAcquire("example:components:rate:" + runId, rule);
			RateLimitDecision second = rateLimiter.tryAcquire("example:components:rate:" + runId, rule);
			RateLimitDecision rejected = rateLimiter.tryAcquire("example:components:rate:" + runId, rule);
			if (!first.isAllowed() || !second.isAllowed() || rejected.isAllowed()) {
				throw new IllegalStateException("Unexpected token-bucket decisions");
			}

			IdempotencyFingerprint fingerprint = IdempotencyFingerprint.of(sha256("order=42;amount=500"));
			IdempotencyRequest request = IdempotencyRequest.newRequest("example:components:checkout:" + runId,
					fingerprint, Duration.ofSeconds(30), Duration.ofMinutes(10));
			IdempotencyClaim claim = idempotency.acquire(request);
			if (!claim.isAcquired()) {
				throw new IllegalStateException("The first idempotent request was not admitted");
			}
			byte[] businessResult = "accepted".getBytes(StandardCharsets.UTF_8);
			idempotency
				.complete(IdempotencyCompletion.withResult(request, businessResult, "utf-8", Duration.ofMinutes(5)));
			IdempotencyClaim duplicate = idempotency.acquire(request);
			IdempotencyResult replay = idempotency.findResult(request.getKey())
				.orElseThrow(() -> new IllegalStateException("The idempotent result was not retained"));

			bloom.add("customer-42");
			boolean bloomHit = bloom.mightContain("customer-42");

			cache.put("42", "cached:42");
			CacheGetResult<String> cached = cache.get("42");
			if (!cached.isFound()) {
				throw new IllegalStateException("The cached value was not found");
			}
			result = new ComponentsResult(first.isAllowed() && second.isAllowed(), !rejected.isAllowed(),
					!duplicate.isAcquired(), new String(replay.getPayload(), StandardCharsets.UTF_8), bloomHit,
					cached.getValue());
		}
		this.lastResult = result;
		log.info(
				"components demo: rate-limit rejected={}, duplicate rejected={}, replay='{}', bloomHit={}, "
						+ "cachedValue='{}'",
				result.rateLimitRejected(), result.duplicateRejected(), result.replayedResult(), result.bloomHit(),
				result.cachedValue());
	}

	public ComponentsResult getLastResult() {
		return this.lastResult;
	}

	private static String sha256(String value) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	/** Observable outcomes asserted by the real-Redis integration test. */
	public record ComponentsResult(boolean rateLimitAllowed, boolean rateLimitRejected, boolean duplicateRejected,
			String replayedResult, boolean bloomHit, String cachedValue) {
	}

}

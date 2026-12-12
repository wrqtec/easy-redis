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

package io.github.easyredis.buildtests.stress;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Optional;
import java.util.Properties;

import io.github.easyredis.cache.CacheLoadResult;
import io.github.easyredis.cache.CacheSettings;
import io.github.easyredis.cache.MultiLevelCache;
import io.github.easyredis.cache.CacheKeyEncoder;
import io.github.easyredis.cache.MultiLevelCaches;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.idempotency.IdempotencyClaim;
import io.github.easyredis.idempotency.IdempotencyCompletion;
import io.github.easyredis.idempotency.IdempotencyFingerprint;
import io.github.easyredis.idempotency.IdempotencyRecord;
import io.github.easyredis.idempotency.IdempotencyRequest;
import io.github.easyredis.idempotency.IdempotencyResult;
import io.github.easyredis.idempotency.IdempotencyStore;
import io.github.easyredis.idempotency.IdempotencyStores;
import io.github.easyredis.lock.EasyRedisLock;
import io.github.easyredis.lock.EasyRedisLocks;
import io.github.easyredis.lock.LockHandle;

/** Entry point launched as an independent operating-system process. */
public final class MultiProcessStressWorker {

	private static final int LOCK_ITERATIONS = 30;

	private static final int SHARED_KEYS = 50;

	private MultiProcessStressWorker() {
	}

	public static void main(String[] args) throws Exception {
		if (args.length != 5) {
			throw new IllegalArgumentException("Usage: <kind> <host> <port> <worker-id> <report>");
		}
		String kind = args[0];
		Path report = Paths.get(args[4]);
		try (RealStressClient resources = new RealStressClient("stress-" + kind + "-" + args[3], args[1],
				Integer.parseInt(args[2]))) {
			Properties result = new Properties();
			switch (kind) {
				case "lock":
					runLock(resources, result);
					break;
				case "idempotency":
					runIdempotency(resources, result);
					break;
				case "cache":
					runCache(resources, result);
					break;
				default:
					throw new IllegalArgumentException("Unknown stress kind: " + kind);
			}
			result.setProperty("status", "PASS");
			Files.createDirectories(report.getParent());
			try (java.io.Writer writer = Files.newBufferedWriter(report, StandardCharsets.UTF_8)) {
				result.store(writer, "real multi-process worker");
			}
		}
	}

	private static void runLock(RealStressClient resources, Properties result) {
		try (EasyRedisLock lock = EasyRedisLocks.create(resources.client())) {
			for (int i = 0; i < LOCK_ITERATIONS; i++) {
				try (LockHandle ignored = lock.tryAcquire("multi-lock", Duration.ofSeconds(10))
					.orElseThrow(() -> new IllegalStateException("Lock wait timed out"))) {
					String previous = resources.client().string().get("lock-counter", String.class);
					int next = (previous != null ? Integer.parseInt(previous) : 0) + 1;
					Thread.sleep(2);
					resources.client().string().set("lock-counter", Integer.toString(next));
				}
			}
			result.setProperty("operations", Integer.toString(LOCK_ITERATIONS));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Lock worker interrupted", ex);
		}
	}

	private static void runIdempotency(RealStressClient resources, Properties result) throws Exception {
		EasyRedisClient client = resources.client();
		try (IdempotencyStore store = IdempotencyStores.create(client)) {
			int claims = 0;
			for (int i = 0; i < SHARED_KEYS; i++) {
				String key = "request-" + i;
				IdempotencyRequest request = IdempotencyRequest.newRequest(key,
						IdempotencyFingerprint.of("0000000000000000000000000000000000000000000000000000000000000000"),
						Duration.ofSeconds(30), Duration.ofSeconds(60));
				IdempotencyClaim claim = store.acquire(request);
				if (claim.isAcquired()) {
					claims++;
					String previous = client.string().get("idempotency-counter", String.class);
					int next = (previous != null ? Integer.parseInt(previous) : 0) + 1;
					client.string().set("idempotency-counter", Integer.toString(next));
					store.complete(IdempotencyCompletion.withResult(request, "done".getBytes(StandardCharsets.UTF_8),
							"utf8-stress", Duration.ofSeconds(30)));
				}
				Optional<IdempotencyResult> replay = Optional.empty();
				long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
				while (!replay.isPresent() && System.nanoTime() < deadline) {
					Optional<IdempotencyRecord> record = store.find(key);
					if (record.isPresent()) {
						replay = store.findResult(key);
					}
					if (!replay.isPresent()) {
						Thread.sleep(10);
					}
				}
				if (!replay.isPresent()
						|| !"done".equals(new String(replay.get().getPayload(), StandardCharsets.UTF_8))) {
					throw new IllegalStateException("Missing or corrupt idempotent result for " + key);
				}
			}
			result.setProperty("claims", Integer.toString(claims));
			result.setProperty("operations", Integer.toString(SHARED_KEYS));
		}
	}

	private static void runCache(RealStressClient resources, Properties result) throws Exception {
		EasyRedisClient client = resources.client();
		io.github.easyredis.cache.CacheLoader<String, String> loader = key -> {
			client.string().increment("cache-loader-counter");
			Thread.sleep(2);
			return CacheLoadResult.of("value-" + key);
		};
		CacheSettings settings = CacheSettings.builder()
			.remoteTtl(Duration.ofSeconds(30))
			.localTtl(Duration.ofSeconds(30))
			.localRefreshAfter(Duration.ofSeconds(29))
			.ttlJitter(Duration.ZERO)
			.staleWindow(Duration.ZERO)
			.build();
		try (MultiLevelCache<String, String> cache = MultiLevelCaches.builder(client, "multiprocess", loader)
			.serializer(resources.serializer())
			.keyEncoder(CacheKeyEncoder.stringKeys())
			.valueType(String.class)
			.settings(settings)
			.build()) {
			for (int i = 0; i < SHARED_KEYS; i++) {
				String key = "key-" + i;
				String value = cache.get(key).getValue();
				if (!("value-" + key).equals(value)) {
					throw new IllegalStateException("Unexpected cache value for " + key + ": " + value);
				}
			}
			result.setProperty("operations", Integer.toString(SHARED_KEYS));
		}
	}

}

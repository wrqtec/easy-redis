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
package io.github.easyredis.core.hotkey;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.HotKeySettings;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.key.KeyPrefixStrategy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class HotKeyDetectorTests {

	private static final char[] SECRET = "0123456789abcdef-test-secret".toCharArray();

	@Test
	void disabledDetectorDoesNotEncodeOrSampleKeys() {
		KeyCodec codec = KeyCodec.of(() -> {
			throw new AssertionError("disabled sampling must not resolve a tenant prefix");
		}, "channels:");
		try (HotKeyDetector detector = new HotKeyDetector(HotKeySettings.defaults())) {
			detector.record(codec, "customer:42");
			assertThat(detector.isEnabled()).isFalse();
			assertThat(detector.snapshot().getCommandsTotal()).isZero();
			assertThat(detector.snapshot().getTopKeys()).isEmpty();
		}
	}

	@Test
	void ranksBoundedTopNUsingHmacOfPhysicalKey() throws Exception {
		AtomicLong clock = new AtomicLong(1_000);
		try (HotKeyDetector detector = new HotKeyDetector(settings(2, 3), clock::get)) {
			KeyCodec codec = KeyCodec.of(KeyPrefixStrategy.fixed("shop:"), "channels:");
			record(detector, codec, "hot", 5);
			record(detector, codec, "warm", 3);
			record(detector, codec, "cold", 1);

			HotKeySnapshot snapshot = detector.snapshot();
			assertThat(snapshot.getCommandsTotal()).isEqualTo(9);
			assertThat(snapshot.getSampledTotal()).isEqualTo(9);
			assertThat(snapshot.getTrackedKeys()).isEqualTo(3);
			assertThat(snapshot.getTopKeys()).hasSize(2);
			assertThat(snapshot.getTopKeys().get(0).getHmac()).isEqualTo(hmac("shop:hot"));
			assertThat(snapshot.getTopKeys().get(0).getSampledCount()).isEqualTo(5);
			assertThat(snapshot.getTopKeys().get(0).getEstimatedCount()).isEqualTo(5);
			assertThat(snapshot.getTopKeys().get(1).getHmac()).isEqualTo(hmac("shop:warm"));
			assertThat(snapshot.getTopKeys().get(0).getHmac()).hasSize(64).doesNotContain("hot");
		}
	}

	@Test
	void sameLogicalKeyHasDifferentIdentityAcrossTenantNamespaces() throws Exception {
		AtomicReference<String> tenant = new AtomicReference<>("alpha");
		KeyCodec codec = KeyCodec.of(() -> "app:" + tenant.get() + ':', "channels:");
		try (HotKeyDetector detector = new HotKeyDetector(settings(10, 1), System::currentTimeMillis)) {
			detector.record(codec, "record:42");
			tenant.set("beta");
			detector.record(codec, "record:42");

			assertThat(detector.snapshot().getTopKeys()).extracting(HotKeyEntry::getHmac)
				.containsExactlyInAnyOrder(hmac("app:alpha:record:42"), hmac("app:beta:record:42"));
		}
	}

	@Test
	void fullBucketRejectsOnlyNewIdentitiesUntilRotation() {
		AtomicLong clock = new AtomicLong(10_000);
		try (HotKeyDetector detector = new HotKeyDetector(settings(1, 1, 1), clock::get)) {
			KeyCodec codec = KeyCodec.of(KeyPrefixStrategy.fixed(""), "channels:");
			detector.record(codec, "first");
			detector.record(codec, "first");
			detector.record(codec, "second");
			assertThat(detector.droppedCount()).isEqualTo(1);
			assertThat(detector.trackedKeyCount()).isEqualTo(1);

			clock.addAndGet(1_000);
			detector.record(codec, "second");
			assertThat(detector.droppedCount()).isEqualTo(1);
			assertThat(detector.snapshot().getTopKeys()).hasSize(1);
		}
	}

	@Test
	void slidingWindowExpiresOldIdentitiesWithoutBackgroundThread() {
		AtomicLong clock = new AtomicLong(20_000);
		try (HotKeyDetector detector = new HotKeyDetector(settings(10, 1), clock::get)) {
			detector.record(KeyCodec.of(KeyPrefixStrategy.fixed(""), "channels:"), "short-lived");
			assertThat(detector.trackedKeyCount()).isEqualTo(1);
			clock.addAndGet(10_001);
			assertThat(detector.trackedKeyCount()).isZero();
			assertThat(detector.snapshot().getTopKeys()).isEmpty();
			assertThat(detector.commandCount()).isEqualTo(1);
		}
	}

	@Test
	void concurrentKnownKeyUpdatesPreserveCounts() throws Exception {
		int threads = 4;
		int callsPerThread = 2_000;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		try (HotKeyDetector detector = new HotKeyDetector(settings(10, 1), System::currentTimeMillis)) {
			KeyCodec codec = KeyCodec.of(KeyPrefixStrategy.fixed("concurrent:"), "channels:");
			List<Future<?>> futures = new ArrayList<>();
			for (int thread = 0; thread < threads; thread++) {
				futures.add(executor.submit(() -> {
					ready.countDown();
					start.await();
					record(detector, codec, "shared", callsPerThread);
					return null;
				}));
			}
			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			for (Future<?> future : futures) {
				future.get(10, TimeUnit.SECONDS);
			}
			assertThat(detector.snapshot().getTopKeys().get(0).getSampledCount()).isEqualTo(threads * callsPerThread);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	void observationAtBucketBoundaryIsNotDropped() {
		AtomicLong clock = new AtomicLong(999);
		try (HotKeyDetector detector = new HotKeyDetector(settings(10, 1), clock::getAndIncrement)) {
			KeyCodec codec = KeyCodec.of(KeyPrefixStrategy.fixed("boundary:"), "channels:");
			detector.record(codec, "shared");
			assertThat(detector.snapshot().getTopKeys().get(0).getSampledCount()).isEqualTo(1);
		}
	}

	@Test
	void validatesSamplingAndSecretBounds() {
		assertThatIllegalArgumentException().isThrownBy(() -> HotKeySettings.builder().sampleRate(Double.NaN).build());
		assertThatIllegalArgumentException()
			.isThrownBy(() -> HotKeySettings.builder().enabled(true).hmacSecret("short".toCharArray()).build());
		assertThatIllegalArgumentException()
			.isThrownBy(() -> HotKeySettings.builder().maxTrackedKeysPerBucket(0).build());
	}

	private static HotKeySettings settings(int topN, long minSampleCount) {
		return settings(topN, minSampleCount, 16);
	}

	private static HotKeySettings settings(int topN, long minSampleCount, int capacity) {
		return HotKeySettings.builder()
			.enabled(true)
			.sampleRate(1)
			.window(Duration.ofSeconds(10))
			.maxTrackedKeysPerBucket(capacity)
			.topN(topN)
			.minSampleCount(minSampleCount)
			.hmacSecret(SECRET)
			.build();
	}

	private static void record(HotKeyDetector detector, KeyCodec codec, String key, int count) {
		for (int index = 0; index < count; index++) {
			detector.record(codec, key);
		}
	}

	private static String hmac(String value) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(new String(SECRET).getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		StringBuilder result = new StringBuilder();
		for (byte item : mac.doFinal(value.getBytes(StandardCharsets.UTF_8))) {
			result.append(String.format("%02x", item & 0xff));
		}
		return result.toString();
	}

}

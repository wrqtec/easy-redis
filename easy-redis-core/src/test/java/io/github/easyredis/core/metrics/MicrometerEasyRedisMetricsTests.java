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
package io.github.easyredis.core.metrics;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.HotKeySettings;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.hotkey.HotKeyDetector;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.key.KeyPrefixStrategy;
import io.github.easyredis.core.transport.BlockingCommandPool;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link MicrometerEasyRedisMetrics} against a real
 * {@link SimpleMeterRegistry}.
 *
 * @author Easy Redis contributors
 */
class MicrometerEasyRedisMetricsTests {

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

	@Test
	void recordsCommandTimerWithWhitelistedTagsOnly() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		metrics.recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(3));
		metrics.recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(5));
		metrics.recordCommand("string.get", CommandOutcome.FAILURE, Duration.ofMillis(1));
		io.micrometer.core.instrument.Timer timer = this.registry.find(EasyRedisMeters.COMMAND_DURATION)
			.tags(EasyRedisMeters.TAG_INSTANCE, "orders", EasyRedisMeters.TAG_COMMAND, "string.get",
					EasyRedisMeters.TAG_OUTCOME, "success")
			.timer();
		assertThat(timer).isNotNull();
		assertThat(timer.count()).isEqualTo(2);
		assertThat(timer.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS)).isEqualTo(8.0d);
		assertThat(this.registry.find(EasyRedisMeters.COMMAND_DURATION)
			.tags(EasyRedisMeters.TAG_OUTCOME, "failure")
			.timer()).isNotNull();
	}

	@Test
	void commandTimerCacheKeepsOutcomeMetersLazyAndDistinct() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		metrics.recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(3));
		io.micrometer.core.instrument.Timer success = this.registry.find(EasyRedisMeters.COMMAND_DURATION)
			.tags(EasyRedisMeters.TAG_COMMAND, "string.get", EasyRedisMeters.TAG_OUTCOME, "success")
			.timer();

		metrics.recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(5));
		metrics.recordCommand("string.get", CommandOutcome.FAILURE, Duration.ofMillis(1));
		metrics.recordCommand("string.set", CommandOutcome.SUCCESS, Duration.ofMillis(7));

		assertThat(this.registry.find(EasyRedisMeters.COMMAND_DURATION)
			.tags(EasyRedisMeters.TAG_COMMAND, "string.get", EasyRedisMeters.TAG_OUTCOME, "success")
			.timer()).isSameAs(success);
		assertThat(success.count()).isEqualTo(2);
		assertThat(success.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS)).isEqualTo(8.0d);
		assertThat(this.registry.getMeters()
			.stream()
			.filter((meter) -> meter.getId().getName().equals(EasyRedisMeters.COMMAND_DURATION))
			.count()).isEqualTo(3);
		assertThat(this.registry.find(EasyRedisMeters.COMMAND_DURATION)
			.tags(EasyRedisMeters.TAG_OUTCOME, "unknown")
			.timer()).isNull();
	}

	@Test
	void unknownOutcomeIncrementsTheDedicatedCounter() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		metrics.recordCommand("string.set", CommandOutcome.UNKNOWN, Duration.ofMillis(9));
		assertThat(this.registry.find(EasyRedisMeters.COMMAND_RESULT_UNKNOWN)
			.tags(EasyRedisMeters.TAG_COMMAND, "string.set")
			.counter()).isNotNull();
		assertThat(this.registry.find(EasyRedisMeters.COMMAND_RESULT_UNKNOWN)
			.tags(EasyRedisMeters.TAG_COMMAND, "string.set")
			.counter()
			.count()).isEqualTo(1.0d);
	}

	@Test
	void slowCommandsAreCountedPerCommand() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		metrics.recordSlowCommand("hash.getAll");
		metrics.recordSlowCommand("hash.getAll");
		assertThat(this.registry.find(EasyRedisMeters.COMMAND_SLOW)
			.tags(EasyRedisMeters.TAG_COMMAND, "hash.getAll")
			.counter()
			.count()).isEqualTo(2.0d);
	}

	@Test
	void percentileHistogramPublishesRealBuckets() {
		io.micrometer.prometheusmetrics.PrometheusMeterRegistry prometheusRegistry = new io.micrometer.prometheusmetrics.PrometheusMeterRegistry(
				io.micrometer.prometheusmetrics.PrometheusConfig.DEFAULT);
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(prometheusRegistry, "orders",
				MetricsSettings.builder().percentileHistogram(true).build());
		metrics.recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(3));
		io.micrometer.core.instrument.Timer timer = prometheusRegistry.find(EasyRedisMeters.COMMAND_DURATION)
			.tags(EasyRedisMeters.TAG_COMMAND, "string.get")
			.timer();
		assertThat(timer).isNotNull();
		io.micrometer.core.instrument.distribution.CountAtBucket[] buckets = timer.takeSnapshot().histogramCounts();
		assertThat(buckets.length).isGreaterThan(0);
		assertThat(buckets[buckets.length - 1].count()).isEqualTo(1.0d);
		prometheusRegistry.close();
	}

	@Test
	void disabledSettingsRecordNothing() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.builder().enabled(false).build());
		metrics.recordCommand("string.get", CommandOutcome.SUCCESS, Duration.ofMillis(3));
		metrics.recordSlowCommand("string.get");
		metrics.recordRateLimitRejection();
		metrics.recordRateLimitFailure();
		metrics.recordRateLimitFailOpen();
		metrics.recordRateLimitClockRollback();
		metrics.recordGenerationRetirement("expired");
		metrics.recordGenerationResourceExpired("scan");
		metrics.recordPubSubResubscribe("failure", Duration.ofMillis(1));
		metrics.bindGenerationGauges("orders", () -> 1, () -> 2L);
		metrics.bindHotKeyGauges("orders", enabledHotKeys());
		assertThat(this.registry.getMeters()).isEmpty();
	}

	@Test
	void backpressureGaugesReflectTheGuard() throws Exception {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		BackpressureGuard guard = new BackpressureGuard(CapacitySettings.builder().build(), "orders");
		metrics.bindBackpressureGauges("orders", guard);
		assertThat(this.registry.get(EasyRedisMeters.BACKPRESSURE_IN_FLIGHT).gauge().value()).isEqualTo(0.0d);
		try (BackpressureGuard.Permit permit = guard.acquire(Duration.ofSeconds(1), 128)) {
			assertThat(this.registry.get(EasyRedisMeters.BACKPRESSURE_IN_FLIGHT).gauge().value()).isEqualTo(1.0d);
			assertThat(this.registry.get(EasyRedisMeters.BACKPRESSURE_QUEUED_BYTES).gauge().value()).isEqualTo(128.0d);
		}
		assertThat(this.registry.get(EasyRedisMeters.BACKPRESSURE_IN_FLIGHT).gauge().value()).isEqualTo(0.0d);
	}

	@Test
	void poolGaugesReflectTheBlockingCommandPool() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		BlockingCommandPool pool = new BlockingCommandPool(() -> {
			throw new UnsupportedOperationException("connections are not borrowed in this test");
		}, 2, "orders");
		try {
			metrics.bindBlockingPoolGauges("orders", pool);
			assertThat(this.registry.get(EasyRedisMeters.POOL_ACTIVE)
				.tags(EasyRedisMeters.TAG_INSTANCE, "orders")
				.gauge()
				.value()).isEqualTo(0.0d);
			assertThat(this.registry.get(EasyRedisMeters.POOL_IDLE)
				.tags(EasyRedisMeters.TAG_INSTANCE, "orders")
				.gauge()
				.value()).isEqualTo(0.0d);
		}
		finally {
			pool.close();
		}
	}

	@Test
	void pubSubSubscriptionGaugeReflectsTheLiveCount() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		AtomicInteger subscriptions = new AtomicInteger();
		metrics.bindPubSubSubscriptionGauge("orders", subscriptions::get);
		assertThat(this.registry.get(EasyRedisMeters.PUBSUB_SUBSCRIPTIONS)
			.tags(EasyRedisMeters.TAG_INSTANCE, "orders")
			.gauge()
			.value()).isEqualTo(0.0d);
		subscriptions.set(3);
		assertThat(this.registry.get(EasyRedisMeters.PUBSUB_SUBSCRIPTIONS)
			.tags(EasyRedisMeters.TAG_INSTANCE, "orders")
			.gauge()
			.value()).isEqualTo(3.0d);
		subscriptions.decrementAndGet();
		assertThat(this.registry.get(EasyRedisMeters.PUBSUB_SUBSCRIPTIONS)
			.tags(EasyRedisMeters.TAG_INSTANCE, "orders")
			.gauge()
			.value()).isEqualTo(2.0d);
	}

	@Test
	void rateLimitCountersUseOnlyTheInstanceTag() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		metrics.recordRateLimitRejection();
		metrics.recordRateLimitFailure();
		metrics.recordRateLimitFailOpen();
		metrics.recordRateLimitClockRollback();
		assertThat(this.registry.get(EasyRedisMeters.RATELIMIT_REJECTED).counter().count()).isEqualTo(1.0d);
		assertThat(this.registry.get(EasyRedisMeters.RATELIMIT_FAILURES).counter().count()).isEqualTo(1.0d);
		assertThat(this.registry.get(EasyRedisMeters.RATELIMIT_FAIL_OPEN).counter().count()).isEqualTo(1.0d);
		assertThat(this.registry.get(EasyRedisMeters.RATELIMIT_CLOCK_ROLLBACK).counter().count()).isEqualTo(1.0d);
		assertThat(this.registry.get(EasyRedisMeters.RATELIMIT_FAIL_OPEN).counter().getId().getTags())
			.containsExactly(io.micrometer.core.instrument.Tag.of(EasyRedisMeters.TAG_INSTANCE, "orders"));
	}

	@Test
	void generationMetersRecordBoundedLifecycleOutcomes() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		AtomicInteger retiring = new AtomicInteger(2);
		AtomicInteger leases = new AtomicInteger(3);
		metrics.bindGenerationGauges("orders", retiring::get, leases::get);
		metrics.recordGenerationRetirement("expired");
		metrics.recordGenerationResourceExpired("scan");
		metrics.recordPubSubResubscribe("success", Duration.ofMillis(7));
		assertThat(this.registry.get(EasyRedisMeters.GENERATION_RETIRING).gauge().value()).isEqualTo(2.0d);
		assertThat(this.registry.get(EasyRedisMeters.GENERATION_LEASES).gauge().value()).isEqualTo(3.0d);
		assertThat(this.registry.get(EasyRedisMeters.GENERATION_RETIREMENTS)
			.tags(EasyRedisMeters.TAG_OUTCOME, "expired")
			.counter()
			.count()).isEqualTo(1.0d);
		assertThat(this.registry.get(EasyRedisMeters.GENERATION_RESOURCE_EXPIRED)
			.tags(EasyRedisMeters.TAG_RESOURCE, "scan")
			.counter()
			.count()).isEqualTo(1.0d);
		assertThat(this.registry.get(EasyRedisMeters.PUBSUB_RESUBSCRIBE)
			.tags(EasyRedisMeters.TAG_OUTCOME, "success")
			.counter()
			.count()).isEqualTo(1.0d);
		assertThat(this.registry.get(EasyRedisMeters.PUBSUB_RESUBSCRIBE_GAP)
			.tags(EasyRedisMeters.TAG_OUTCOME, "success")
			.timer()
			.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS)).isEqualTo(7.0d);
	}

	@Test
	void hotKeyMetersExposeOnlyInstanceTagsAndNoRawKeys() {
		MicrometerEasyRedisMetrics metrics = new MicrometerEasyRedisMetrics(this.registry, "orders",
				MetricsSettings.defaults());
		try (HotKeyDetector hotKeys = enabledHotKeys()) {
			KeyCodec codec = KeyCodec.of(KeyPrefixStrategy.fixed("private:"), "channels:");
			hotKeys.record(codec, "customer-secret-name");
			hotKeys.record(codec, "customer-secret-name");
			metrics.bindHotKeyGauges("orders", hotKeys);

			assertThat(this.registry.get(EasyRedisMeters.HOTKEY_COMMANDS).functionCounter().count()).isEqualTo(2);
			assertThat(this.registry.get(EasyRedisMeters.HOTKEY_SAMPLED).functionCounter().count()).isEqualTo(2);
			assertThat(this.registry.get(EasyRedisMeters.HOTKEY_DROPPED).functionCounter().count()).isZero();
			assertThat(this.registry.get(EasyRedisMeters.HOTKEY_TRACKED).gauge().value()).isEqualTo(1);
			assertThat(this.registry.get(EasyRedisMeters.HOTKEY_TOPN).gauge().value()).isEqualTo(1);
			assertThat(this.registry.getMeters()).allSatisfy(meter -> {
				assertThat(meter.getId().getTags())
					.containsExactly(io.micrometer.core.instrument.Tag.of(EasyRedisMeters.TAG_INSTANCE, "orders"));
				assertThat(meter.getId().getTags().toString()).doesNotContain("customer-secret-name");
			});
		}
	}

	@Test
	void constructorRejectsNullRegistry() {
		org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
			.isThrownBy(() -> new MicrometerEasyRedisMetrics(null, "orders", MetricsSettings.defaults()));
	}

	private static HotKeyDetector enabledHotKeys() {
		return new HotKeyDetector(HotKeySettings.builder()
			.enabled(true)
			.sampleRate(1)
			.minSampleCount(1)
			.hmacSecret("0123456789abcdef-test-secret".toCharArray())
			.build());
	}

}

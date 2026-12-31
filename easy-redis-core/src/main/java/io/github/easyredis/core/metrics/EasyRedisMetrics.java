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
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

import io.github.easyredis.core.hotkey.HotKeyView;
import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.transport.BlockingCommandPool;

/**
 * Metrics facade for one instance. The core execution engine records through this
 * interface only; {@link #noop() noop} drops everything so the core runtime has no
 * Micrometer dependency. The Boot layer binds {@link MicrometerEasyRedisMetrics} when a
 * {@code MeterRegistry} is available (SPI: user-supplied registry wins).
 *
 * <p>
 * Implementations must be thread-safe and non-blocking: recording is on the command hot
 * path. All tag values passed here must come from the bounded whitelist documented in
 * {@link EasyRedisMeters}.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisMetrics {

	/**
	 * Record one command execution.
	 * @param command short constant label (for example {@code "string.get"})
	 * @param outcome bounded outcome tag
	 * @param elapsed total client-side latency including admission
	 */
	void recordCommand(String command, CommandOutcome outcome, Duration elapsed);

	/**
	 * Record one command execution without requiring a {@link Duration} allocation on the
	 * hot path. Implementations with a nanosecond-native timer can override this method;
	 * other implementations retain the original duration-based contract.
	 * @param command short constant label (for example {@code "string.get"})
	 * @param outcome bounded outcome tag
	 * @param elapsedNanos total client-side latency in nanoseconds
	 */
	default void recordCommandNanos(String command, CommandOutcome outcome, long elapsedNanos) {
		recordCommand(command, outcome, Duration.ofNanos(elapsedNanos));
	}

	/**
	 * Record one slow command (latency beyond the configured slow-log threshold).
	 * @param command short constant label
	 */
	void recordSlowCommand(String command);

	/**
	 * Bind the backpressure gauges (in-flight permits, waiting callers, queued bytes) to
	 * the given guard. Called once at client construction.
	 * @param instanceName logical instance name
	 * @param guard the per-instance guard
	 */
	default void bindBackpressureGauges(String instanceName, BackpressureGuard guard) {
	}

	/**
	 * Bind the blocking-pool water-level gauges ({@code easyredis.pool.active},
	 * {@code easyredis.pool.idle}) to the given pool. Called once at client construction.
	 * @param instanceName logical instance name
	 * @param pool the per-instance blocking command pool
	 */
	default void bindBlockingPoolGauges(String instanceName, BlockingCommandPool pool) {
	}

	/**
	 * Bind the active-subscription gauge ({@code easyredis.pubsub.subscriptions}) to the
	 * given live count source. Called once at client construction.
	 * @param instanceName logical instance name
	 * @param activeSubscriptionCount live count of active subscriptions
	 */
	default void bindPubSubSubscriptionGauge(String instanceName, IntSupplier activeSubscriptionCount) {
	}

	/** Record one definitive rate-limit rejection. */
	default void recordRateLimitRejection() {
	}

	/** Record one rate-limit Redis/script failure, before applying failure policy. */
	default void recordRateLimitFailure() {
	}

	/** Record one invocation allowed by fail-open after a rate-limit failure. */
	default void recordRateLimitFailOpen() {
	}

	/** Record one Redis server-clock rollback observed by a rate-limit script. */
	default void recordRateLimitClockRollback() {
	}

	/** Record one generation retirement outcome: drained, expired or closed. */
	default void recordGenerationRetirement(String outcome) {
	}

	/** Record expiry of a bounded generation resource kind. */
	default void recordGenerationResourceExpired(String resource) {
	}

	/** Record a Pub/Sub resubscription and its interruption gap. */
	default void recordPubSubResubscribe(String outcome, Duration gap) {
	}

	/** Bind generation retirement and lease gauges. */
	default void bindGenerationGauges(String instanceName, IntSupplier retiringGenerations, LongSupplier activeLeases) {
	}

	/** Bind instance-only hot-key counters and bounded Top-N gauges. */
	default void bindHotKeyGauges(String instanceName, HotKeyView hotKeys) {
	}

	/**
	 * @return a metrics facade that records nothing
	 */
	static EasyRedisMetrics noop() {
		return NoopEasyRedisMetrics.INSTANCE;
	}

}

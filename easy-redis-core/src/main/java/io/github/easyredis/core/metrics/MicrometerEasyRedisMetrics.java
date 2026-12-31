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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.hotkey.HotKeyView;
import io.github.easyredis.core.config.MetricsSettings;
import io.github.easyredis.core.transport.BlockingCommandPool;

/**
 * Micrometer binding of {@link EasyRedisMetrics}. Meters are created lazily per bounded
 * tag combination and cached; tags come only from the {@link EasyRedisMeters} whitelist.
 * When {@link MetricsSettings#isPercentileHistogram() isPercentileHistogram} is on,
 * timers publish a percentile histogram so P99 is computed server-side from real buckets.
 *
 * <p>
 * When metrics are disabled in the settings this binding still exists but records
 * nothing; removing Micrometer from the classpath entirely is equally safe because the
 * core never loads this class without a registry being supplied.
 *
 * @author Easy Redis contributors
 */
public final class MicrometerEasyRedisMetrics implements EasyRedisMetrics {

	private static final int COMMAND_OUTCOME_COUNT = CommandOutcome.values().length;

	private final MeterRegistry registry;

	private final String instanceName;

	private final MetricsSettings settings;

	private final ConcurrentMap<String, AtomicReferenceArray<Timer>> timers = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, Counter> slowCounters = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, Counter> unknownCounters = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, Counter> rateLimitCounters = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, Counter> generationCounters = new ConcurrentHashMap<>();

	private final ConcurrentMap<String, Timer> resubscribeTimers = new ConcurrentHashMap<>();

	/*
	 * Micrometer gauges hold their state weakly; retain the fixed set of lambda
	 * suppliers.
	 */
	private final ConcurrentMap<String, Object> gaugeStates = new ConcurrentHashMap<>();

	/**
	 * Create the binding for one instance.
	 * @param registry the meter registry, never {@code null}
	 * @param instanceName the logical instance name
	 * @param settings the metrics settings, never {@code null}
	 */
	public MicrometerEasyRedisMetrics(MeterRegistry registry, String instanceName, MetricsSettings settings) {
		if (registry == null) {
			throw new IllegalArgumentException("registry must not be null");
		}
		if (instanceName == null || instanceName.isEmpty()) {
			throw new IllegalArgumentException("instanceName must not be empty");
		}
		if (settings == null) {
			throw new IllegalArgumentException("settings must not be null");
		}
		this.registry = registry;
		this.instanceName = instanceName;
		this.settings = settings;
	}

	@Override
	public void recordCommand(String command, CommandOutcome outcome, Duration elapsed) {
		if (!this.settings.isEnabled()) {
			return;
		}
		timer(command, outcome).record(elapsed);
		if (outcome == CommandOutcome.UNKNOWN) {
			recordUnknown(command);
		}
	}

	@Override
	public void recordCommandNanos(String command, CommandOutcome outcome, long elapsedNanos) {
		if (!this.settings.isEnabled()) {
			return;
		}
		timer(command, outcome).record(elapsedNanos, TimeUnit.NANOSECONDS);
		if (outcome == CommandOutcome.UNKNOWN) {
			recordUnknown(command);
		}
	}

	private void recordUnknown(String command) {
		this.unknownCounters
			.computeIfAbsent(command,
					(key) -> Counter.builder(EasyRedisMeters.COMMAND_RESULT_UNKNOWN)
						.tags(EasyRedisMeters.TAG_INSTANCE, this.instanceName, EasyRedisMeters.TAG_COMMAND, key)
						.description("Commands that failed after dispatch with an unknown result and were not replayed")
						.register(this.registry))
			.increment();
	}

	@Override
	public void recordSlowCommand(String command) {
		if (!this.settings.isEnabled()) {
			return;
		}
		this.slowCounters
			.computeIfAbsent(command,
					(key) -> Counter.builder(EasyRedisMeters.COMMAND_SLOW)
						.tags(EasyRedisMeters.TAG_INSTANCE, this.instanceName, EasyRedisMeters.TAG_COMMAND, key)
						.description("Commands whose client-side latency exceeded the slow-log threshold")
						.register(this.registry))
			.increment();
	}

	@Override
	public void bindBackpressureGauges(String instanceName, BackpressureGuard guard) {
		if (!this.settings.isEnabled()) {
			return;
		}
		int maxInFlight = guard.getMaxInFlight();
		Gauge.builder(EasyRedisMeters.BACKPRESSURE_IN_FLIGHT, guard, (g) -> maxInFlight - g.getAvailablePermits())
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Currently held in-flight command permits")
			.register(this.registry);
		Gauge.builder(EasyRedisMeters.BACKPRESSURE_WAITING, guard, BackpressureGuard::getWaitingCallers)
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Callers waiting for an in-flight permit")
			.register(this.registry);
		Gauge.builder(EasyRedisMeters.BACKPRESSURE_QUEUED_BYTES, guard, BackpressureGuard::getQueuedBytes)
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Currently reserved queued bytes")
			.register(this.registry);
	}

	@Override
	public void bindBlockingPoolGauges(String instanceName, BlockingCommandPool pool) {
		if (!this.settings.isEnabled()) {
			return;
		}
		Gauge.builder(EasyRedisMeters.POOL_ACTIVE, pool, BlockingCommandPool::getActiveCount)
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Blocking-pool connections currently borrowed by callers")
			.register(this.registry);
		Gauge.builder(EasyRedisMeters.POOL_IDLE, pool, BlockingCommandPool::getIdleCount)
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Blocking-pool connections currently idle")
			.register(this.registry);
	}

	@Override
	public void bindPubSubSubscriptionGauge(String instanceName, IntSupplier activeSubscriptionCount) {
		if (!this.settings.isEnabled()) {
			return;
		}
		Gauge.builder(EasyRedisMeters.PUBSUB_SUBSCRIPTIONS,
				retainGaugeState(EasyRedisMeters.PUBSUB_SUBSCRIPTIONS, activeSubscriptionCount), IntSupplier::getAsInt)
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Currently active pub/sub subscriptions")
			.register(this.registry);
	}

	@Override
	public void recordRateLimitRejection() {
		incrementRateLimit(EasyRedisMeters.RATELIMIT_REJECTED, "Definitive rate-limit rejections");
	}

	@Override
	public void recordRateLimitFailure() {
		incrementRateLimit(EasyRedisMeters.RATELIMIT_FAILURES, "Rate-limit Redis and script failures");
	}

	@Override
	public void recordRateLimitFailOpen() {
		incrementRateLimit(EasyRedisMeters.RATELIMIT_FAIL_OPEN,
				"Invocations admitted without a rate-limit decision by fail-open");
	}

	@Override
	public void recordRateLimitClockRollback() {
		incrementRateLimit(EasyRedisMeters.RATELIMIT_CLOCK_ROLLBACK,
				"Redis server-clock rollbacks observed by rate limiting");
	}

	@Override
	public void recordGenerationRetirement(String outcome) {
		generationCounter(EasyRedisMeters.GENERATION_RETIREMENTS, EasyRedisMeters.TAG_OUTCOME, outcome,
				"Client generation retirements by bounded outcome");
	}

	@Override
	public void recordGenerationResourceExpired(String resource) {
		generationCounter(EasyRedisMeters.GENERATION_RESOURCE_EXPIRED, EasyRedisMeters.TAG_RESOURCE, resource,
				"Generation resources expired by bounded resource kind");
	}

	@Override
	public void recordPubSubResubscribe(String outcome, Duration gap) {
		if (!this.settings.isEnabled()) {
			return;
		}
		generationCounter(EasyRedisMeters.PUBSUB_RESUBSCRIBE, EasyRedisMeters.TAG_OUTCOME, outcome,
				"Pub/Sub generation resubscription outcomes");
		this.resubscribeTimers
			.computeIfAbsent(outcome,
					key -> Timer.builder(EasyRedisMeters.PUBSUB_RESUBSCRIBE_GAP)
						.tags(EasyRedisMeters.TAG_INSTANCE, this.instanceName, EasyRedisMeters.TAG_OUTCOME, key)
						.description("Pub/Sub resubscription attempt duration during generation retirement")
						.register(this.registry))
			.record(gap);
	}

	@Override
	public void bindGenerationGauges(String instanceName, IntSupplier retiringGenerations, LongSupplier activeLeases) {
		if (!this.settings.isEnabled()) {
			return;
		}
		Gauge
			.builder(EasyRedisMeters.GENERATION_RETIRING,
					retainGaugeState(EasyRedisMeters.GENERATION_RETIRING, retiringGenerations), IntSupplier::getAsInt)
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Currently retiring client generations")
			.register(this.registry);
		Gauge
			.builder(EasyRedisMeters.GENERATION_LEASES,
					retainGaugeState(EasyRedisMeters.GENERATION_LEASES, activeLeases), LongSupplier::getAsLong)
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Currently held client generation leases")
			.register(this.registry);
	}

	@Override
	public void bindHotKeyGauges(String instanceName, HotKeyView hotKeys) {
		if (!this.settings.isEnabled() || !hotKeys.isEnabled()) {
			return;
		}
		functionCounter(EasyRedisMeters.HOTKEY_COMMANDS, hotKeys, HotKeyView::commandCount,
				"Commands considered by hot-key sampling");
		functionCounter(EasyRedisMeters.HOTKEY_SAMPLED, hotKeys, HotKeyView::sampledCount,
				"Commands selected by hot-key sampling");
		functionCounter(EasyRedisMeters.HOTKEY_DROPPED, hotKeys, HotKeyView::droppedCount,
				"New sampled identities rejected by bounded bucket capacity");
		Gauge.builder(EasyRedisMeters.HOTKEY_TRACKED, hotKeys, HotKeyView::trackedKeyCount)
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Distinct HMAC identities in the active hot-key window")
			.register(this.registry);
		Gauge.builder(EasyRedisMeters.HOTKEY_TOPN, hotKeys, (view) -> view.snapshot().getTopKeys().size())
			.tags(EasyRedisMeters.TAG_INSTANCE, instanceName)
			.description("Current hot-key Top-N result size")
			.register(this.registry);
	}

	private <T> T retainGaugeState(String name, T state) {
		this.gaugeStates.putIfAbsent(name, state);
		return state;
	}

	private void functionCounter(String name, HotKeyView hotKeys,
			java.util.function.ToDoubleFunction<HotKeyView> function, String description) {
		FunctionCounter.builder(name, hotKeys, function)
			.tags(EasyRedisMeters.TAG_INSTANCE, this.instanceName)
			.description(description)
			.register(this.registry);
	}

	private void generationCounter(String name, String tagName, String tagValue, String description) {
		if (!this.settings.isEnabled()) {
			return;
		}
		this.generationCounters
			.computeIfAbsent(name + "|" + tagValue,
					key -> Counter.builder(name)
						.tags(EasyRedisMeters.TAG_INSTANCE, this.instanceName, tagName, tagValue)
						.description(description)
						.register(this.registry))
			.increment();
	}

	private void incrementRateLimit(String name, String description) {
		if (!this.settings.isEnabled()) {
			return;
		}
		this.rateLimitCounters
			.computeIfAbsent(name,
					(key) -> Counter.builder(key)
						.tags(EasyRedisMeters.TAG_INSTANCE, this.instanceName)
						.description(description)
						.register(this.registry))
			.increment();
	}

	private Timer timer(String command, CommandOutcome outcome) {
		AtomicReferenceArray<Timer> commandTimers = this.timers.get(command);
		if (commandTimers == null) {
			AtomicReferenceArray<Timer> candidate = new AtomicReferenceArray<>(COMMAND_OUTCOME_COUNT);
			commandTimers = this.timers.putIfAbsent(command, candidate);
			if (commandTimers == null) {
				commandTimers = candidate;
			}
		}
		int outcomeIndex = outcome.ordinal();
		Timer timer = commandTimers.get(outcomeIndex);
		if (timer == null) {
			Timer candidate = newTimer(command, outcome);
			if (commandTimers.compareAndSet(outcomeIndex, null, candidate)) {
				return candidate;
			}
			timer = commandTimers.get(outcomeIndex);
		}
		return timer;
	}

	private Timer newTimer(String command, CommandOutcome outcome) {
		Timer.Builder builder = Timer.builder(EasyRedisMeters.COMMAND_DURATION)
			.tags(EasyRedisMeters.TAG_INSTANCE, this.instanceName, EasyRedisMeters.TAG_COMMAND, command,
					EasyRedisMeters.TAG_OUTCOME, outcome.tagValue())
			.description("Client-side command latency including admission and queueing");
		if (this.settings.isPercentileHistogram()) {
			builder.publishPercentileHistogram();
		}
		return builder.register(this.registry);
	}

}

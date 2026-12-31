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

/**
 * Versioned catalog of every meter this library publishes. Meter names and tag keys are a
 * public, stable contract: they are never renamed in a patch or minor release, only
 * extended. The human-readable catalog with semantics and compatibility policy lives in
 * {@code docs/operations/metrics-catalog.md} and is versioned together with these
 * constants.
 *
 * <p>
 * Tag cardinality is bounded by construction: tags come only from the fixed whitelist
 * {@code instance} (the configured logical instance name), {@code command} (a short
 * constant label such as {@code "string.get"}) and {@code outcome}
 * ({@code success|failure|unknown}). Keys, key patterns, exception messages and channel
 * names are never meter tags.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisMeters {

	/**
	 * Catalog version, bumped when meters are added or change semantics.
	 */
	public static final String CATALOG_VERSION = "5";

	/**
	 * Tag key for the logical instance name.
	 */
	public static final String TAG_INSTANCE = "instance";

	/**
	 * Tag key for the short constant command label.
	 */
	public static final String TAG_COMMAND = "command";

	/**
	 * Tag key for the command outcome.
	 */
	public static final String TAG_OUTCOME = "outcome";

	/** Tag key for the bounded generation resource kind. */
	public static final String TAG_RESOURCE = "resource";

	/**
	 * Timer: client-side command latency, including admission and queueing. P99 must be
	 * derived from the published percentile histogram. Tags: instance, command, outcome.
	 */
	public static final String COMMAND_DURATION = "easyredis.command.duration";

	/**
	 * Counter: commands whose latency exceeded the slow-log threshold. Tags: instance,
	 * command.
	 */
	public static final String COMMAND_SLOW = "easyredis.command.slow";

	/**
	 * Counter: commands that failed after dispatch with an unknown result and were not
	 * replayed. Tags: instance, command.
	 */
	public static final String COMMAND_RESULT_UNKNOWN = "easyredis.command.result.unknown";

	/**
	 * Gauge: currently held in-flight permits. Tags: instance.
	 */
	public static final String BACKPRESSURE_IN_FLIGHT = "easyredis.backpressure.inflight";

	/**
	 * Gauge: callers waiting for an in-flight permit. Tags: instance.
	 */
	public static final String BACKPRESSURE_WAITING = "easyredis.backpressure.waiting";

	/**
	 * Gauge: currently reserved queued bytes. Tags: instance.
	 */
	public static final String BACKPRESSURE_QUEUED_BYTES = "easyredis.backpressure.queued.bytes";

	/**
	 * Gauge: blocking-pool connections currently borrowed by callers. Tags: instance.
	 */
	public static final String POOL_ACTIVE = "easyredis.pool.active";

	/**
	 * Gauge: blocking-pool connections idle in the pool. Tags: instance.
	 */
	public static final String POOL_IDLE = "easyredis.pool.idle";

	/**
	 * Gauge: currently active pub/sub subscriptions. Tags: instance.
	 */
	public static final String PUBSUB_SUBSCRIPTIONS = "easyredis.pubsub.subscriptions";

	/** Counter: generation retirement results (drained/expired/closed). */
	public static final String GENERATION_RETIREMENTS = "easyredis.generation.retirements";

	/** Gauge: currently retiring client generations. */
	public static final String GENERATION_RETIRING = "easyredis.generation.retiring";

	/** Gauge: currently held generation leases. */
	public static final String GENERATION_LEASES = "easyredis.generation.leases";

	/** Counter: expired generation resources by bounded resource kind. */
	public static final String GENERATION_RESOURCE_EXPIRED = "easyredis.generation.resource.expired";

	/** Counter: Pub/Sub resubscription outcomes after generation retirement. */
	public static final String PUBSUB_RESUBSCRIBE = "easyredis.pubsub.resubscribe";

	/**
	 * Timer: Pub/Sub resubscription attempt duration. A success approximates the
	 * interruption window; a failure does not mark the end of message loss.
	 */
	public static final String PUBSUB_RESUBSCRIBE_GAP = "easyredis.pubsub.resubscribe.gap";

	/** Function counter: commands seen by hot-key sampling. Tags: instance. */
	public static final String HOTKEY_COMMANDS = "easyredis.hotkey.commands";

	/** Function counter: commands selected by hot-key sampling. Tags: instance. */
	public static final String HOTKEY_SAMPLED = "easyredis.hotkey.sampled";

	/**
	 * Function counter: new sampled identities rejected by bucket capacity. Tags:
	 * instance.
	 */
	public static final String HOTKEY_DROPPED = "easyredis.hotkey.dropped";

	/** Gauge: distinct HMAC identities in the active sliding window. Tags: instance. */
	public static final String HOTKEY_TRACKED = "easyredis.hotkey.tracked";

	/** Gauge: current Top-N result size, never the key identity. Tags: instance. */
	public static final String HOTKEY_TOPN = "easyredis.hotkey.topn";

	/** Counter: definitive rate-limit rejections. Tags: instance. */
	public static final String RATELIMIT_REJECTED = "easyredis.ratelimit.rejected";

	/**
	 * Counter: rate-limit Redis/script failures before failure policy. Tags: instance.
	 */
	public static final String RATELIMIT_FAILURES = "easyredis.ratelimit.failures";

	/** Counter: invocations admitted without a decision by fail-open. Tags: instance. */
	public static final String RATELIMIT_FAIL_OPEN = "easyredis.ratelimit.failopen";

	/**
	 * Counter: Redis server-clock rollbacks observed by rate limiting. Tags: instance.
	 */
	public static final String RATELIMIT_CLOCK_ROLLBACK = "easyredis.ratelimit.clock.rollback";

	private EasyRedisMeters() {
	}

}

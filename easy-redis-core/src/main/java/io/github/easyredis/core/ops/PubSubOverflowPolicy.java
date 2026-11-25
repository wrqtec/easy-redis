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
package io.github.easyredis.core.ops;

/**
 * What happens when a listener's bounded dispatch queue is full. Redis Pub/Sub is
 * at-most-once: an overflowed message cannot be pushed back to Redis, so every policy is
 * a deliberate, observable form of message loss chosen per subscription — never a silent
 * global drop.
 */
public enum PubSubOverflowPolicy {

	/**
	 * Reject the incoming message, count it and log a sampled warning. This is the
	 * default for plain business listeners: the newest message is lost, the backlog is
	 * preserved in order.
	 */
	DROP_NEWEST,

	/**
	 * Evict the oldest queued message to make room for the newest. Intended for
	 * coalescible signals such as lock wake-ups, where any wake-up is as good as the last
	 * and a periodic recheck provides the safety net.
	 */
	DROP_OLDEST,

	/**
	 * Invoke the subscription's {@link PubSubOverflowHandler} and drop the incoming
	 * message. Intended for cache invalidation, where the handler clears the affected
	 * local namespace instead of tracking individual keys.
	 */
	CALLBACK

}

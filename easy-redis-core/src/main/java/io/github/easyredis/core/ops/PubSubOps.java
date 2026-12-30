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
 * Pub/Sub operations. Publishing goes through the normal master connection; subscriptions
 * run on a dedicated Pub/Sub connection and dispatch to an independent bounded business
 * thread pool, so a slow listener never blocks the Netty IO thread. Messages of one
 * subscription are delivered in order.
 * <p>
 * Channels use the instance's {@code channel-prefix}, not the key prefix. Redis Pub/Sub
 * is at-most-once: subscribers that are offline or reconnecting lose messages; queue
 * overflow applies the per-subscription {@link PubSubOverflowPolicy}. Do not build
 * reliable messaging on top of this API — use Redis Streams or an MQ instead.
 */
public interface PubSubOps {

	/**
	 * Publish a serialized value to a channel.
	 * @param channel the logical channel name
	 * @param value the value to publish
	 * @return the number of subscribers that received the message
	 */
	long publish(String channel, Object value);

	/**
	 * Subscribe to a channel with the default {@link PubSubOverflowPolicy#DROP_NEWEST
	 * DROP_NEWEST} policy.
	 * @param channel the logical channel name
	 * @param listener the listener
	 * @return the subscription handle
	 */
	PubSubSubscription subscribe(String channel, PubSubMessageListener listener);

	/**
	 * Subscribe to a channel with an explicit overflow policy.
	 * @param channel the logical channel name
	 * @param listener the listener
	 * @param overflowPolicy the queue overflow policy
	 * @return the subscription handle
	 */
	PubSubSubscription subscribe(String channel, PubSubMessageListener listener, PubSubOverflowPolicy overflowPolicy);

	/**
	 * Subscribe to a channel with the {@link PubSubOverflowPolicy#CALLBACK CALLBACK}
	 * policy.
	 * @param channel the logical channel name
	 * @param listener the listener
	 * @param overflowHandler invoked when the bounded queue overflows (e.g. clear the
	 * local cache namespace)
	 * @return the subscription handle
	 */
	PubSubSubscription subscribe(String channel, PubSubMessageListener listener, PubSubOverflowHandler overflowHandler);

	/**
	 * Subscribe to a channel pattern with the default
	 * {@link PubSubOverflowPolicy#DROP_NEWEST DROP_NEWEST} policy.
	 * @param pattern the logical channel pattern (glob style)
	 * @param listener the listener
	 * @return the subscription handle
	 */
	PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener);

	/**
	 * Subscribe to a channel pattern with an explicit overflow policy.
	 * @param pattern the logical channel pattern (glob style)
	 * @param listener the listener
	 * @param overflowPolicy the queue overflow policy
	 * @return the subscription handle
	 */
	PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener, PubSubOverflowPolicy overflowPolicy);

	/**
	 * Subscribe to a channel pattern with the {@link PubSubOverflowPolicy#CALLBACK
	 * CALLBACK} policy.
	 * @param pattern the logical channel pattern (glob style)
	 * @param listener the listener
	 * @param overflowHandler invoked when the bounded queue overflows
	 * @return the subscription handle
	 */
	PubSubSubscription psubscribe(String pattern, PubSubMessageListener listener,
			PubSubOverflowHandler overflowHandler);

}

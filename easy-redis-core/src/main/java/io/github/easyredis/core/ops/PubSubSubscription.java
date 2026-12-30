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
 * Handle of one active subscription. {@link #close() close} unsubscribes (idempotent);
 * queued but undelivered messages are dropped at that point. Redis Pub/Sub is
 * at-most-once: during reconnect windows messages are lost regardless of this handle.
 */
public interface PubSubSubscription extends AutoCloseable {

	/**
	 * The logical channel or pattern this subscription registered.
	 * @return the logical channel name
	 */
	String getChannel();

	/**
	 * Whether this subscription is still active.
	 * @return {@code true} until closed
	 */
	boolean isActive();

	/**
	 * Unsubscribe and release the dispatch queue; idempotent.
	 */
	@Override
	void close();

}

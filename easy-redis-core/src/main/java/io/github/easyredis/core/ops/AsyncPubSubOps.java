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

import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous publish. Subscriptions are lifecycle-bound, not command-bound, so they
 * live on {@link PubSubOps} only. Async calls never auto-retry.
 */
public interface AsyncPubSubOps {

	/**
	 * Publish a serialized value to a channel.
	 * @param channel the logical channel name
	 * @param value the value to publish
	 * @return a future of the number of subscribers that received the message
	 */
	CompletableFuture<Long> publish(String channel, Object value);

}

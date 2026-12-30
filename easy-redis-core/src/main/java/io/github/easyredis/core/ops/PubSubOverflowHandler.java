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
 * Callback for {@link PubSubOverflowPolicy#CALLBACK CALLBACK}. Runs on a dispatcher
 * thread: it must be fast, must not block and must not throw. Typical implementations
 * clear the local cache namespace whose invalidations overflowed.
 */
@FunctionalInterface
public interface PubSubOverflowHandler {

	/**
	 * A listener queue overflowed.
	 * @param instanceName the Redis instance
	 * @param channel the logical channel name (without the channel prefix)
	 */
	void onOverflow(String instanceName, String channel);

}

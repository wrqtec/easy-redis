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
package io.github.easyredis.ratelimit;

import io.github.easyredis.core.ops.EasyRedisClient;

/** Factory for {@link EasyRedisRateLimiter} managers. */
public final class EasyRedisRateLimiters {

	private EasyRedisRateLimiters() {
	}

	/** Create a manager with default settings and no additional listener. */
	public static EasyRedisRateLimiter create(EasyRedisClient client) {
		return create(client, RateLimitSettings.defaults(), RateLimitEventListener.noop());
	}

	/** Create a manager with custom settings and no additional listener. */
	public static EasyRedisRateLimiter create(EasyRedisClient client, RateLimitSettings settings) {
		return create(client, settings, RateLimitEventListener.noop());
	}

	/** Create a manager with custom settings and an operational event listener. */
	public static EasyRedisRateLimiter create(EasyRedisClient client, RateLimitSettings settings,
			RateLimitEventListener listener) {
		if (client == null || settings == null || listener == null) {
			throw new IllegalArgumentException("client, settings and listener must not be null");
		}
		return new DefaultEasyRedisRateLimiter(client, settings, listener);
	}

}

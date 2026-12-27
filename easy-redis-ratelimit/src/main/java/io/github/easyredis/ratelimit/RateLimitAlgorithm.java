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

/** Redis-backed rate-limit algorithms (design section 11.2). */
public enum RateLimitAlgorithm {

	/** Fixed-point continuously refilled bucket, initially full. */
	TOKEN_BUCKET,

	/** Exact per-request ZSET log; every unit of cost is one uniquely named entry. */
	SLIDING_WINDOW_LOG

}

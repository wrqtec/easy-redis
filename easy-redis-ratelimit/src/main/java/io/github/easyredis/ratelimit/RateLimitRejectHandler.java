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

/** SPI replacing the business invocation after a definitive rejection. */
@FunctionalInterface
public interface RateLimitRejectHandler {

	/**
	 * Handle rejection without executing the business method; throw or return a
	 * compatible degraded value.
	 */
	Object handle(RateLimitRejectContext context);

	/**
	 * @return the built-in handler throwing {@link RateLimitExceededException}
	 */
	static RateLimitRejectHandler throwing() {
		return (context) -> {
			throw new RateLimitExceededException(context.getKey(), context.getDecision());
		};
	}

}

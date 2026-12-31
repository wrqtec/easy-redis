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
package io.github.easyredis.lock;

/**
 * SPI invoked when a {@code @EasyLock} method under {@link LockFailurePolicy#FAIL_CLOSED
 * FAIL_CLOSED} definitively failed to acquire the lock within the wait window (design
 * section 11.1 and section 13 extension points).
 *
 * <p>
 * The handler is invoked <b>instead of</b> the business method; the method body never
 * runs without the lock. Implementations normally throw {@link LockNotAcquiredException}
 * (the built-in default) or return a degraded result compatible with the method return
 * type. A handler must never let the protected business logic execute as if the lock were
 * held — the aspect structurally replaces the invocation with the handler call, so this
 * contract is about what the handler itself does, not about a flag the aspect honors.
 *
 * <p>
 * Handlers are resolved per redis instance by the Spring aspect: an
 * {@code @EasyRedisInstance}-qualified bean for the instance wins, then a single global
 * (unqualified) bean, then the built-in {@link #throwing() throwing} default.
 *
 * @author Easy Redis contributors
 */
@FunctionalInterface
public interface LockFailureHandler {

	/**
	 * Handle a definitive not-acquired outcome.
	 * @param context the failure context
	 * @return the value returned to the caller of the business method (a degraded
	 * result); implementations that reject simply throw
	 */
	Object handle(LockFailureContext context);

	/**
	 * The built-in default handler: always throws {@link LockNotAcquiredException}
	 * carrying the lock name.
	 * @return the rejecting handler
	 */
	static LockFailureHandler throwing() {
		return (context) -> {
			throw new LockNotAcquiredException(context.getLockName());
		};
	}

}

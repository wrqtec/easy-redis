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
 * Failure policy of {@link EasyLock#failurePolicy() failurePolicy} when the lock could
 * definitively not be acquired within the wait window (design section 11.1).
 *
 * <p>
 * This policy only governs the definitive not-acquired outcome. Redis errors, interrupted
 * waits and result-unknown acquisitions always fail closed and propagate their exception
 * ({@code LockResultUnknownException}, {@code LockInterruptedException},
 * {@code EasyRedisLockException}) regardless of this policy.
 *
 * @author Easy Redis contributors
 */
public enum LockFailurePolicy {

	/**
	 * Fail closed (default): the business method never executes without the lock. The
	 * invocation is delegated to the configured {@code LockFailureHandler} bean, whose
	 * default throws {@link LockNotAcquiredException} carrying the lock name. A handler
	 * may return a degraded result, but it must never run the protected business logic
	 * pretending the lock is held.
	 */
	FAIL_CLOSED,

	/**
	 * Fail open: the business method executes <b>without holding the lock</b>. This is a
	 * deliberate, dangerous trade-off: mutual exclusion is silently gone for that
	 * invocation. The aspect logs a warning on every occurrence; use only where
	 * best-effort locking is genuinely acceptable.
	 */
	FAIL_OPEN

}

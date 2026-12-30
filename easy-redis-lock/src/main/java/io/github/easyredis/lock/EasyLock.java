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

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declarative distributed lock on a Spring bean method (design section 11.1 and the
 * unified annotation contract of design section 11). The aspect registered by the Boot
 * auto-configurations acquires the named lock through
 * {@link EasyRedisLock#tryAcquire(String, java.time.Duration, LockOptions)} before the
 * method runs and releases it in a {@code finally} block, so there is no window in which
 * the business method executes without holding the acquired lock.
 *
 * <p>
 * Semantics:
 * <ul>
 * <li>The method is intercepted through a Spring AOP proxy at order {@code -300} (outside
 * idempotency/cache/user-transaction advisors, inside rate limiting). Self-invocation
 * ({@code this.lockedMethod()}) does <b>not</b> go through the proxy and therefore does
 * <b>not</b> acquire any lock.</li>
 * <li>An empty acquisition result (the server definitively reported the lock held by
 * someone else for the whole wait window) is governed by {@link #failurePolicy()
 * failurePolicy}: {@link LockFailurePolicy#FAIL_CLOSED FAIL_CLOSED} delegates to the
 * {@link LockFailureHandler} bean (default: throw {@link LockNotAcquiredException});
 * {@link LockFailurePolicy#FAIL_OPEN FAIL_OPEN} executes the method without holding the
 * lock.</li>
 * <li>Redis errors, interrupted waits and result-unknown acquisitions always fail closed
 * and propagate {@code EasyRedisLockException} / {@code LockInterruptedException} /
 * {@code LockResultUnknownException} regardless of {@link #failurePolicy()
 * failurePolicy}.</li>
 * <li>A lock lost while held (renewal failure, fixed-lease expiry, shutdown invalidation)
 * transitions the session to {@code LOST} and alarms through the
 * {@code LockEventListener}; the release at the end of the method then surfaces
 * {@code LockLostException} instead of silently continuing.</li>
 * </ul>
 *
 * <p>
 * This annotation lives in the lock module and has no Spring dependency; the AOP support
 * is assembled by {@code easy-redis-autoconfigure-boot2} and
 * {@code easy-redis-autoconfigure-boot3}.
 *
 * @author Easy Redis contributors
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface EasyLock {

	/**
	 * SpEL expression evaluating to the non-blank lock name. The evaluation context
	 * exposes the method arguments as {@code #p0}/{@code #a0} and by parameter name (the
	 * build compiles with {@code -parameters}), plus {@code #method}, {@code #target} and
	 * bean references through the {@code @beanName} syntax. On Redis Cluster, embed a
	 * hash tag (for example {@code "order:{42}:pay"}) so the lock key and its fencing
	 * counter stay on one slot.
	 * @return the SpEL key expression
	 */
	String key();

	/**
	 * Maximum time to wait for acquisition, in the duration text format accepted by
	 * {@link LockDurations} (for example {@code "500ms"}, {@code "3s"}, {@code "1m"}).
	 * Must be positive.
	 * @return the wait time text
	 */
	String waitTime() default "3s";

	/**
	 * Fixed lease in the {@link LockDurations} text format, or empty (default) for
	 * watchdog mode with the manager default lease (30 seconds renewed at lease/3). A
	 * fixed lease is never renewed; the session is declared {@code LOST} when the local
	 * monotonic deadline passes, so the business must finish within the lease.
	 * @return the fixed lease text, or empty for watchdog mode
	 */
	String leaseTime() default "";

	/**
	 * Redis instance name. Empty (default) resolves the Primary instance; only the
	 * explicit value {@code "default"} selects the real {@code default} instance. An
	 * unknown name fails the invocation with {@code ER-CFG-009}, and an empty value with
	 * no resolvable primary fails with {@code ER-CFG-010} — never silently routed.
	 * @return the instance name
	 */
	String instance() default "";

	/**
	 * Request a fencing token (see {@link LockOptions#fencing() fencing}). The token is
	 * exposed through {@code LockHandle#getFencingToken()} on the programmatic API; the
	 * protected resource must atomically reject generations at or below the maximum token
	 * it has already seen — the lock component only generates the token, it cannot
	 * validate the resource layer on its behalf.
	 * @return whether fencing is requested
	 */
	boolean fencing() default false;

	/**
	 * Failure policy for the definitive not-acquired outcome. Defaults to
	 * {@link LockFailurePolicy#FAIL_CLOSED FAIL_CLOSED}.
	 * @return the failure policy
	 */
	LockFailurePolicy failurePolicy() default LockFailurePolicy.FAIL_CLOSED;

}

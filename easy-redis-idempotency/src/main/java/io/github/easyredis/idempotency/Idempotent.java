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
package io.github.easyredis.idempotency;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Idempotent business method. Boot2/Boot3 evaluate string attributes as explicit SpEL
 * expressions and apply the same state and transaction contract.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {

	/** Logical idempotency key expression. */
	String key();

	/** Easy Redis instance name; empty selects the primary instance. */
	String instance() default "";

	/** Stable business operation; empty uses the concrete method signature. */
	String operation() default "";

	/** Optional tenant expression; no implicit security-context lookup. */
	String tenant() default "";

	/** Optional subject expression; no implicit security-context lookup. */
	String subject() default "";

	/** Processing lease, for example {@code 30s}. */
	String processingTimeout() default "30s";

	/** State-record retention, for example {@code 24h}. */
	String recordRetention() default "24h";

	/** Whether to serialize and retain the first business result. */
	boolean cacheResult() default false;

	/** Independent result TTL, for example {@code 5m}. */
	String resultTtl() default "5m";

	/** Maximum serialized result size in bytes; overflow after commit is UNKNOWN. */
	int maxResultBytes() default 1_048_576;

	/** Optional serializer id; empty uses the instance serializer. */
	String serializer() default "";

	/** Rollback handling; RELEASE is only for operations without side effects. */
	IdempotencyFailurePolicy failurePolicy() default IdempotencyFailurePolicy.RETAIN;

}

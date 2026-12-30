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
package io.github.easyredis.core.policy;

/**
 * Policy for the TTL of an already existing key when it is overwritten
 * ({@code easy.redis.ttl.existing-ttl}). {@link #PRESERVE PRESERVE} keeps the remaining
 * TTL (SET uses {@code KEEPTTL}); {@link #REFRESH REFRESH} lets the write reset the TTL
 * like a plain Redis SET. Collection TTL adjustments must be applied atomically
 * (same-slot Lua or an exclusive transaction) — never as a write-then-EXPIRE sequence,
 * which would leak a permanent key on crash.
 *
 * @author Easy Redis contributors
 */
public enum ExistingTtlMode {

	/**
	 * Keep the TTL of an existing key when overwriting it.
	 */
	PRESERVE,

	/**
	 * Overwriting resets the TTL to the value carried by the write (or none).
	 */
	REFRESH

}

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
package io.github.easyredis.core.config;

/**
 * Read routing preference. Every mode defaults to {@link #MASTER MASTER}; replica reads
 * are an explicit, eventually-consistent choice. Component-internal connections
 * (lock/idempotency/rate-limit/Bloom filter metadata) are always master-pinned and never
 * honor this setting.
 *
 * @author Easy Redis contributors
 */
public enum ReadPreference {

	/**
	 * Read and write on the master. The only default-consistent choice.
	 */
	MASTER,

	/**
	 * Read from replicas only. Eventually consistent; a replica may lag or be stale.
	 */
	REPLICA,

	/**
	 * Prefer replicas, fall back to the master when none is available.
	 */
	PREFER_REPLICA

}

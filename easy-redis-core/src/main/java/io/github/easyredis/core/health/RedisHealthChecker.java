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
package io.github.easyredis.core.health;

/**
 * Probes one Redis instance and reports its layered health (design §12). Implementations
 * bound every probe to a short timeout, cache the result briefly to rate-limit probing,
 * and never probe the same instance concurrently (single-flight). {@link #check() check}
 * never throws: probe failures are reported as {@link RedisHealthStatus#DOWN DOWN}.
 *
 * @author Easy Redis contributors
 */
public interface RedisHealthChecker {

	/**
	 * Return the logical instance name this checker probes.
	 * @return the instance name
	 */
	String instanceName();

	/**
	 * Return the current health, probing at most once per configured cache TTL.
	 * @return the health result, never {@code null}
	 */
	RedisHealth check();

}

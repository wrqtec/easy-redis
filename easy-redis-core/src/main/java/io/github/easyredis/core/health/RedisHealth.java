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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable health result of one instance: a {@link RedisHealthStatus} plus a sanitized
 * detail map. Details are diagnostic metadata only — the mode, master count, slot
 * coverage, the simple class name of the last probe failure, and similar. They must never
 * contain host names, ports, URIs, user names or credentials (design §12).
 *
 * @author Easy Redis contributors
 */
public final class RedisHealth {

	private final RedisHealthStatus status;

	private final Map<String, Object> details;

	private RedisHealth(RedisHealthStatus status, Map<String, Object> details) {
		this.status = status;
		this.details = Collections.unmodifiableMap(new LinkedHashMap<>(details));
	}

	/**
	 * An {@link RedisHealthStatus#UP UP} result without details.
	 * @return the health result
	 */
	public static RedisHealth up() {
		return up(Collections.emptyMap());
	}

	/**
	 * An {@link RedisHealthStatus#UP UP} result.
	 * @param details sanitized details, never {@code null}
	 * @return the health result
	 */
	public static RedisHealth up(Map<String, Object> details) {
		return of(RedisHealthStatus.UP, details);
	}

	/**
	 * A {@link RedisHealthStatus#DEGRADED DEGRADED} result without details.
	 * @return the health result
	 */
	public static RedisHealth degraded() {
		return degraded(Collections.emptyMap());
	}

	/**
	 * A {@link RedisHealthStatus#DEGRADED DEGRADED} result.
	 * @param details sanitized details, never {@code null}
	 * @return the health result
	 */
	public static RedisHealth degraded(Map<String, Object> details) {
		return of(RedisHealthStatus.DEGRADED, details);
	}

	/**
	 * A {@link RedisHealthStatus#DOWN DOWN} result without details.
	 * @return the health result
	 */
	public static RedisHealth down() {
		return down(Collections.emptyMap());
	}

	/**
	 * A {@link RedisHealthStatus#DOWN DOWN} result.
	 * @param details sanitized details, never {@code null}
	 * @return the health result
	 */
	public static RedisHealth down(Map<String, Object> details) {
		return of(RedisHealthStatus.DOWN, details);
	}

	/**
	 * An {@link RedisHealthStatus#UNKNOWN UNKNOWN} result without details.
	 * @return the health result
	 */
	public static RedisHealth unknown() {
		return unknown(Collections.emptyMap());
	}

	/**
	 * An {@link RedisHealthStatus#UNKNOWN UNKNOWN} result.
	 * @param details sanitized details, never {@code null}
	 * @return the health result
	 */
	public static RedisHealth unknown(Map<String, Object> details) {
		return of(RedisHealthStatus.UNKNOWN, details);
	}

	private static RedisHealth of(RedisHealthStatus status, Map<String, Object> details) {
		if (details == null) {
			throw new IllegalArgumentException("details must not be null");
		}
		return new RedisHealth(status, details);
	}

	/**
	 * Return the status.
	 * @return the status, never {@code null}
	 */
	public RedisHealthStatus getStatus() {
		return this.status;
	}

	/**
	 * Return the sanitized detail map.
	 * @return an unmodifiable view of the details, never {@code null}
	 */
	public Map<String, Object> getDetails() {
		return this.details;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof RedisHealth)) {
			return false;
		}
		RedisHealth other = (RedisHealth) obj;
		return this.status == other.status && this.details.equals(other.details);
	}

	@Override
	public int hashCode() {
		return this.status.hashCode() * 31 + this.details.hashCode();
	}

	@Override
	public String toString() {
		return "RedisHealth{status=" + this.status + ", details=" + this.details + "}";
	}

}

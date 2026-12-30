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
package io.github.easyredis.core.config.spec;

import java.time.Duration;

/**
 * Binding DTO for the dedicated blocking/exclusive connection pool. This is a binding
 * DTO, not the runtime model — {@code null} fields fall back to
 * {@link io.github.easyredis.core.config.PoolSettings} defaults during conversion.
 *
 * @author Easy Redis contributors
 */
public class PoolSpec {

	/**
	 * Maximum pool size (maps to
	 * {@link io.github.easyredis.core.config.PoolSettings#getMaxActive() getMaxActive}).
	 */
	private Integer maxActive;

	/**
	 * Maximum idle connections.
	 */
	private Integer maxIdle;

	/**
	 * Minimum idle connections.
	 */
	private Integer minIdle;

	/**
	 * Borrow wait timeout; bound natively by the Boot {@code Binder}.
	 */
	private Duration maxWait;

	/**
	 * @return the maximum pool size, or {@code null} for the default
	 */
	public Integer getMaxActive() {
		return this.maxActive;
	}

	/**
	 * @param maxActive the maximum pool size
	 */
	public void setMaxActive(Integer maxActive) {
		this.maxActive = maxActive;
	}

	/**
	 * @return the maximum idle connections, or {@code null} for the default
	 */
	public Integer getMaxIdle() {
		return this.maxIdle;
	}

	/**
	 * @param maxIdle the maximum idle connections
	 */
	public void setMaxIdle(Integer maxIdle) {
		this.maxIdle = maxIdle;
	}

	/**
	 * @return the minimum idle connections, or {@code null} for the default
	 */
	public Integer getMinIdle() {
		return this.minIdle;
	}

	/**
	 * @param minIdle the minimum idle connections
	 */
	public void setMinIdle(Integer minIdle) {
		this.minIdle = minIdle;
	}

	/**
	 * @return the borrow wait timeout, or {@code null} for the default
	 */
	public Duration getMaxWait() {
		return this.maxWait;
	}

	/**
	 * @param maxWait the borrow wait timeout
	 */
	public void setMaxWait(Duration maxWait) {
		this.maxWait = maxWait;
	}

}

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
package io.github.easyredis.autoconfigure.boot4;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for the {@code @EasyLock} aspect, bound under
 * {@code easy.redis.lock} (design section 11.1 and the unified annotation contract of
 * design section 11).
 *
 * @author Easy Redis contributors
 */
@ConfigurationProperties("easy.redis.lock")
public class EasyRedisLockProperties {

	/**
	 * Whether the {@code @EasyLock} aspect is active. Defaults to {@code true}; the
	 * aspect is only assembled when the lock module and Spring AOP are on the classpath.
	 */
	private boolean enabled = true;

	/**
	 * Order of the lock advisor. Defaults to {@code -300}: outside idempotency
	 * ({@code -200}), cache ({@code -100}) and user transactions, inside rate limiting
	 * ({@code -400}); see the unified annotation contract in design section 11.
	 */
	private int aspectOrder = -300;

	/**
	 * Return whether the aspect is active.
	 * @return {@code true} when active
	 */
	public boolean isEnabled() {
		return this.enabled;
	}

	/**
	 * Set whether the aspect is active.
	 * @param enabled the enabled flag
	 */
	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	/**
	 * Return the advisor order.
	 * @return the order
	 */
	public int getAspectOrder() {
		return this.aspectOrder;
	}

	/**
	 * Set the advisor order.
	 * @param aspectOrder the order
	 */
	public void setAspectOrder(int aspectOrder) {
		this.aspectOrder = aspectOrder;
	}

}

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
package io.github.easyredis.core.refresh;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;

/**
 * Result of a refresh attempt. Validation and participant failures are represented as
 * values so configuration-center and actuator adapters can publish the same event.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisRefreshResult {

	private final EasyRedisRefreshEvent event;

	EasyRedisRefreshResult(EasyRedisRefreshEvent event) {
		this.event = event;
	}

	public boolean isSuccess() {
		return this.event.getStatus() != EasyRedisRefreshEvent.Status.FAILED;
	}

	public boolean isChanged() {
		return this.event.getStatus() == EasyRedisRefreshEvent.Status.UPDATED;
	}

	public EasyRedisRegistryConfig getCurrentConfig() {
		return this.event.getCurrent();
	}

	public EasyRedisRefreshEvent getEvent() {
		return this.event;
	}

}

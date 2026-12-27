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

import io.github.easyredis.core.refresh.EasyRedisRefreshPort;
import io.github.easyredis.core.refresh.EasyRedisRefreshResult;

import org.springframework.context.ApplicationEvent;
import org.springframework.context.event.SmartApplicationListener;
import org.springframework.core.Ordered;

/**
 * Explicit administrative refresh entry point and optional Spring Cloud refresh bridge.
 * The event type is matched by name so using this integration never requires a Spring
 * Cloud dependency. Failed refreshes are returned as results and published as events by
 * the core port rather than escaping from the application-event multicaster.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisRefreshTrigger implements SmartApplicationListener {

	private static final String ENVIRONMENT_CHANGE_EVENT = "org.springframework.cloud.context.environment.EnvironmentChangeEvent";

	private final EasyRedisRefreshPort refreshPort;

	/**
	 * Create a trigger backed by the given port.
	 * @param refreshPort the refresh port
	 */
	public EasyRedisRefreshTrigger(EasyRedisRefreshPort refreshPort) {
		this.refreshPort = refreshPort;
	}

	/**
	 * Re-bind the complete current environment and publish one refresh outcome.
	 * @return the refresh outcome
	 */
	public EasyRedisRefreshResult refresh() {
		return this.refreshPort.refresh();
	}

	@Override
	public boolean supportsEventType(Class<? extends ApplicationEvent> eventType) {
		Class<?> current = eventType;
		while (current != null) {
			if (ENVIRONMENT_CHANGE_EVENT.equals(current.getName())) {
				return true;
			}
			current = current.getSuperclass();
		}
		return false;
	}

	@Override
	public boolean supportsSourceType(Class<?> sourceType) {
		return true;
	}

	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE;
	}

	@Override
	public void onApplicationEvent(ApplicationEvent event) {
		refresh();
	}

}

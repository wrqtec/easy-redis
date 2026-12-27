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

import io.github.easyredis.core.ops.EasyRedisClient;

/**
 * Factory for {@link EasyRedisLock} managers.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisLocks {

	private EasyRedisLocks() {
	}

	/**
	 * Create a lock manager with default settings on the given client.
	 * @param client the core client facade
	 * @return the lock manager
	 */
	public static EasyRedisLock create(EasyRedisClient client) {
		return create(client, LockSettings.defaults());
	}

	/**
	 * Create a lock manager with custom settings on the given client.
	 * @param client the core client facade
	 * @param settings the manager settings
	 * @return the lock manager
	 */
	public static EasyRedisLock create(EasyRedisClient client, LockSettings settings) {
		return create(client, settings, LockEventListener.NOOP);
	}

	/**
	 * Create a lock manager with custom settings and an event listener on the given
	 * client.
	 * @param client the core client facade
	 * @param settings the manager settings
	 * @param listener alarm and observability listener, must not be {@code null}
	 * @return the lock manager
	 */
	public static EasyRedisLock create(EasyRedisClient client, LockSettings settings, LockEventListener listener) {
		if (client == null) {
			throw new IllegalArgumentException("client must not be null");
		}
		if (settings == null) {
			throw new IllegalArgumentException("settings must not be null");
		}
		if (listener == null) {
			throw new IllegalArgumentException("listener must not be null");
		}
		return new DefaultEasyRedisLock(client, settings, listener);
	}

}

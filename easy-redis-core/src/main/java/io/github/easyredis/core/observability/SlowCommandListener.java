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
package io.github.easyredis.core.observability;

/**
 * SPI for custom slow command handling, for example forwarding to an alerting system.
 * Invoked on the slow-log dispatcher thread, never on the Netty IO thread or the command
 * caller thread. Implementations must not throw and must not block; the dispatcher
 * isolates failures so a broken listener cannot affect command execution or other
 * listeners.
 *
 * @author Easy Redis contributors
 */
@FunctionalInterface
public interface SlowCommandListener {

	/**
	 * Handle one slow command event.
	 * @param event the event, never {@code null}
	 */
	void onSlowCommand(SlowCommandEvent event);

}

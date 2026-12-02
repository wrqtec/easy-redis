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
 * Shared no-op binding used when no optional observation integration is available.
 *
 * @author Easy Redis contributors
 */
final class NoopEasyRedisObservation implements EasyRedisObservation {

	static final NoopEasyRedisObservation INSTANCE = new NoopEasyRedisObservation();

	private static final CommandObservation COMMAND = new CommandObservation() {

		@Override
		public Scope openScope() {
			return SCOPE;
		}

		@Override
		public void error(Throwable error) {
		}

		@Override
		public void stop() {
		}

	};

	private static final Scope SCOPE = () -> {
	};

	private NoopEasyRedisObservation() {
	}

	@Override
	public CommandObservation start(String instanceName, String operation) {
		return COMMAND;
	}

}

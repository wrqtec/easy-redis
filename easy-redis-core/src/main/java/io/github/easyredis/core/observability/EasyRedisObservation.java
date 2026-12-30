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
 * Dependency-free observation facade for Redis commands. The Boot 3 adapter binds this
 * facade to Micrometer Observation and the Boot 2 adapter binds it to Brave. With neither
 * optional integration present, {@link #noop() noop} keeps the command path unchanged.
 *
 * <p>
 * Implementations must be thread-safe. A {@link CommandObservation} is created on the
 * calling thread and may be completed on a different thread;
 * {@link CommandObservation#openScope() openScope} is used around synchronous dispatch,
 * asynchronous dispatch and asynchronous completion so tracing context follows the
 * command without inheritable thread-local state.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisObservation {

	/**
	 * Start one command observation using only the low-cardinality whitelist in
	 * {@link EasyRedisObservations}.
	 * @param instanceName configured logical instance name
	 * @param operation short static operation label, such as {@code "string.get"}
	 * @return the started command observation, never {@code null}
	 */
	CommandObservation start(String instanceName, String operation);

	/**
	 * Return a facade that neither creates spans nor changes thread-local context.
	 * @return the shared no-op facade
	 */
	static EasyRedisObservation noop() {
		return NoopEasyRedisObservation.INSTANCE;
	}

	/**
	 * Lifecycle of one command observation. Implementations must allow {@link #stop()
	 * stop} on a different thread from
	 * {@link EasyRedisObservation#start(String, String)}.
	 */
	interface CommandObservation {

		/**
		 * Make this observation current until the returned scope is closed.
		 * @return a scope restoring the previously current observation
		 */
		Scope openScope();

		/**
		 * Record a command failure without adding exception messages as custom
		 * attributes.
		 * @param error command failure
		 */
		void error(Throwable error);

		/**
		 * Finish the observation exactly once after command completion.
		 */
		void stop();

	}

	/**
	 * A scoped activation of a command observation.
	 */
	interface Scope extends AutoCloseable {

		@Override
		void close();

	}

}

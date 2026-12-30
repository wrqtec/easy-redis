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
package io.github.easyredis.core.lifecycle;

/**
 * A named, ordered shutdown action registered with the
 * {@link EasyRedisShutdownCoordinator}. The name identifies the hook in logs and in the
 * {@link ShutdownReport#getFailures() getFailures} list; {@link #close() close} performs
 * the actual stop or release. Implementations must not throw away interruptions silently
 * and must never block unbounded — the coordinator cannot bound arbitrary hook code.
 *
 * @author Easy Redis contributors
 */
public interface NamedCloseable {

	/**
	 * Return a short, stable, non-sensitive name of this hook.
	 * @return the hook name
	 */
	String name();

	/**
	 * Stop or release the underlying component. Exceptions are caught by the coordinator
	 * and recorded; they never abort the remaining shutdown phases.
	 * @throws Exception on failure
	 */
	void close() throws Exception;

	/**
	 * Create a hook from a name and a lambda.
	 * @param name the hook name
	 * @param action the action to run
	 * @return the hook
	 */
	static NamedCloseable of(String name, CloseAction action) {
		if (name == null || action == null) {
			throw new IllegalArgumentException("name and action must not be null");
		}
		return new NamedCloseable() {
			@Override
			public String name() {
				return name;
			}

			@Override
			public void close() throws Exception {
				action.run();
			}
		};
	}

	/**
	 * Lambda-friendly shutdown action.
	 */
	@FunctionalInterface
	interface CloseAction {

		/**
		 * Run the action.
		 * @throws Exception on failure
		 */
		void run() throws Exception;

	}

}

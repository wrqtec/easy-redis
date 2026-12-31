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
package io.github.easyredis.core.scope;

import java.util.concurrent.Callable;

/**
 * One admitted unit of asynchronous work inside an {@link EasyRedisWorkScope}. A token is
 * single-use: exactly one of {@link #run(Runnable) run}, {@link #call(Callable) call} or
 * {@link #close() close} completes it. Running through the token activates the owning
 * {@link CommandContext} on the executing thread and releases the reference when the task
 * finishes — including when the task throws.
 *
 * @author Easy Redis contributors
 */
public interface WorkToken extends AutoCloseable {

	/**
	 * Run the task under the owning command context, then release this reference.
	 * @param task the task to run
	 */
	void run(Runnable task);

	/**
	 * Run the task under the owning command context, then release this reference.
	 * @param task the task to call
	 * @return the task result
	 * @throws Exception when the task throws
	 */
	<T> T call(Callable<T> task) throws Exception;

	/**
	 * Whether this admitted work can still run. Long-lived consumers such as lock leases
	 * poll this state to fail closed after their client generation has been retired.
	 * @return true while the token is unconsumed and its owning scope is valid
	 */
	default boolean isValid() {
		return true;
	}

	/**
	 * Release this reference without running anything. Mandatory when the task was never
	 * enqueued or was cancelled — an unreleased token blocks scope draining. Idempotent.
	 */
	@Override
	void close();

}

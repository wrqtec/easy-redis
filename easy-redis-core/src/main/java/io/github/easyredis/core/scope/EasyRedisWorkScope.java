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

/**
 * A reference-counted admission scope for Redis work (design §14). Scopes aggregate the
 * lifetime of everything a request, component invocation or programmatic block admitted:
 * commands, lock handles, watchdogs, pipeline handles, scan cursors and queued listener
 * tasks.
 *
 * <p>
 * {@code stopAccepting} (during graceful shutdown) only closes admission of new root
 * scopes; already captured work continues. Draining waits for all references to reach
 * zero; on drain timeout every remaining token is invalidated and later internal commands
 * fail fast instead of hanging shutdown.
 *
 * <p>
 * Scopes are process-local admission handles, not distributed security credentials.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisWorkScope extends AutoCloseable {

	/**
	 * Return the unique scope id within its instance.
	 * @return the scope id
	 */
	String scopeId();

	/**
	 * Add one reference for asynchronous work. The returned token must be completed
	 * exactly once — either by running the task through it ({@link WorkToken#run} /
	 * {@link WorkToken#call}) or by {@link WorkToken#close()} when the task was never
	 * enqueued or was cancelled.
	 * @return the work token
	 * @throws io.github.easyredis.core.exception.ScopeInvalidatedException when the scope
	 * no longer accepts work
	 */
	WorkToken capture();

	/**
	 * Whether this scope still accepts captures.
	 * @return true while accepting
	 */
	boolean isAccepting();

	/**
	 * Stop accepting new captures. Already captured tokens stay valid until they complete
	 * or the scope is invalidated by a drain timeout. Idempotent.
	 */
	@Override
	void close();

}

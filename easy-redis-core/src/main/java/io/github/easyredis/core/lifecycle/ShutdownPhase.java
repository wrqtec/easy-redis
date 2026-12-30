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
 * Ordered phases of the bounded graceful shutdown (design §14, ER-133). Shutdown is
 * best-effort: a failure inside one phase is recorded in the
 * {@link ShutdownReport#getUncompletedPhases() getUncompletedPhases} and never skips
 * later phases.
 *
 * @author Easy Redis contributors
 */
public enum ShutdownPhase {

	/**
	 * Detach traffic: stop subscriptions, listener containers, schedulers and every other
	 * entry point that could admit new top-level work.
	 */
	STOP_INGRESS,

	/**
	 * Close admission of new root work scopes; already admitted work keeps running.
	 */
	STOP_ACCEPTING,

	/**
	 * Wait for every captured work reference to complete, bounded by the drain timeout.
	 */
	DRAIN,

	/**
	 * The drain timeout elapsed: remaining scopes were invalidated so later internal
	 * commands fail fast. Only entered when {@link #DRAIN DRAIN} did not complete
	 * cleanly.
	 */
	FORCE_COMPLETE,

	/**
	 * Release resources owned by the instance (pools, coordinators). Connection factory
	 * teardown itself is owned by the transport layer and wired separately.
	 */
	RELEASE_RESOURCES,

	/**
	 * Terminal marker: every phase has run.
	 */
	DONE

}

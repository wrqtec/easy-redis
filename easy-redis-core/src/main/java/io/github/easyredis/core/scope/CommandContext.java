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
 * Immutable identity of the work currently admitted on this thread: which logical
 * instance and which work scope a command belongs to. Internal Redis commands read the
 * context so work that left the originating thread (async callbacks, watchdogs,
 * afterCommit hooks) is still recognized as admitted work of the same scope.
 *
 * <p>
 * Propagation is explicit only: {@link WorkToken#run(Runnable) run} activates the context
 * for the duration of the task. There is deliberately no {@code InheritableThreadLocal} —
 * thread pools would leak admissions silently (design §14, WorkScope lifecycle).
 *
 * @author Easy Redis contributors
 */
public final class CommandContext {

	private static final ThreadLocal<CommandContext> CURRENT = new ThreadLocal<>();

	private final String instanceName;

	private final String scopeId;

	private CommandContext(String instanceName, String scopeId) {
		this.instanceName = instanceName;
		this.scopeId = scopeId;
	}

	/**
	 * Create a context.
	 * @param instanceName the logical instance name
	 * @param scopeId the owning scope id
	 * @return the context
	 */
	public static CommandContext of(String instanceName, String scopeId) {
		if (instanceName == null || scopeId == null) {
			throw new IllegalArgumentException("instance name and scope id are required");
		}
		return new CommandContext(instanceName, scopeId);
	}

	/**
	 * Return the context active on this thread, or {@code null} when none.
	 * @return the current context
	 */
	public static CommandContext current() {
		return CURRENT.get();
	}

	/**
	 * Activate this context on the current thread until the returned handle is closed.
	 * Nested activation restores the previous context on close.
	 * @return the restore handle
	 */
	public Activation activate() {
		CommandContext previous = CURRENT.get();
		CURRENT.set(this);
		return new Activation(previous);
	}

	/**
	 * Return the logical instance name.
	 * @return the instance name
	 */
	public String getInstanceName() {
		return this.instanceName;
	}

	/**
	 * Return the owning scope id.
	 * @return the scope id
	 */
	public String getScopeId() {
		return this.scopeId;
	}

	@Override
	public String toString() {
		return "CommandContext[instance=" + this.instanceName + ", scope=" + this.scopeId + "]";
	}

	/**
	 * Restores the previously active context on close.
	 */
	public static final class Activation implements AutoCloseable {

		private final CommandContext previous;

		private boolean closed;

		private Activation(CommandContext previous) {
			this.previous = previous;
		}

		@Override
		public void close() {
			if (this.closed) {
				return;
			}
			this.closed = true;
			if (this.previous != null) {
				CURRENT.set(this.previous);
			}
			else {
				CURRENT.remove();
			}
		}

	}

}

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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;

import io.github.easyredis.core.exception.ScopeInvalidatedException;

/**
 * Reference-counted default scope. Captures race against close and invalidation with the
 * classic increment-then-recheck pattern; tokens are single-use and release their
 * reference exactly once, whether the task ran, threw, or was never enqueued.
 *
 * @author Easy Redis contributors
 */
final class DefaultWorkScope implements EasyRedisWorkScope {

	private final String instanceName;

	private final String scopeId;

	private final WorkScopeManager owner;

	private final AtomicInteger references = new AtomicInteger();

	private final AtomicBoolean accepting = new AtomicBoolean(true);

	private final CommandContext context;

	private volatile boolean invalidated;

	DefaultWorkScope(String instanceName, String scopeId, WorkScopeManager owner) {
		this.instanceName = instanceName;
		this.scopeId = scopeId;
		this.owner = owner;
		this.context = CommandContext.of(instanceName, scopeId);
	}

	@Override
	public String scopeId() {
		return this.scopeId;
	}

	@Override
	public WorkToken capture() {
		admitReference();
		return new DefaultWorkToken(this);
	}

	@Override
	public <T> T execute(Callable<T> task) throws Exception {
		if (task == null) {
			throw new IllegalArgumentException("task must not be null");
		}
		admitReference();
		try {
			checkUsable();
			try (CommandContext.Activation activation = this.context.activate()) {
				return task.call();
			}
		}
		finally {
			releaseReference();
		}
	}

	private void admitReference() {
		if (!this.accepting.get() || this.invalidated) {
			throw notAccepting();
		}
		this.references.incrementAndGet();
		if (!this.accepting.get() || this.invalidated) {
			releaseReference();
			throw notAccepting();
		}
	}

	private ScopeInvalidatedException notAccepting() {
		return new ScopeInvalidatedException(this.instanceName,
				this.invalidated ? "work scope " + this.scopeId + " was invalidated by a drain timeout"
						: "work scope " + this.scopeId + " is closed and no longer accepts work");
	}

	private void checkUsable() {
		if (this.invalidated) {
			throw new ScopeInvalidatedException(this.instanceName,
					"work scope " + this.scopeId + " was invalidated by a drain timeout; the command was not sent");
		}
	}

	@Override
	public boolean isAccepting() {
		return this.accepting.get() && !this.invalidated;
	}

	boolean isInvalidated() {
		return this.invalidated;
	}

	int activeReferences() {
		return this.references.get();
	}

	void invalidate() {
		this.invalidated = true;
		this.accepting.set(false);
	}

	void releaseReference() {
		int remaining = this.references.decrementAndGet();
		if (remaining < 0) {
			throw new IllegalStateException("scope " + this.scopeId + " reference count went negative");
		}
		this.owner.scopeReferenceReleased(this);
	}

	@Override
	public void close() {
		this.accepting.set(false);
		this.owner.scopeReferenceReleased(this);
	}

	@Override
	public String toString() {
		return "EasyRedisWorkScope[" + this.scopeId + ", refs=" + this.references.get() + "]";
	}

	/**
	 * Single-use token: exactly one completion path releases the captured reference.
	 */
	private static final class DefaultWorkToken implements WorkToken {

		private static final AtomicIntegerFieldUpdater<DefaultWorkToken> CONSUMED = AtomicIntegerFieldUpdater
			.newUpdater(DefaultWorkToken.class, "consumed");

		private final DefaultWorkScope scope;

		private volatile int consumed;

		private DefaultWorkToken(DefaultWorkScope scope) {
			this.scope = scope;
		}

		@Override
		public void run(Runnable task) {
			if (task == null) {
				throw new IllegalArgumentException("task must not be null");
			}
			begin();
			try (CommandContext.Activation activation = this.scope.context.activate()) {
				task.run();
			}
			finally {
				this.scope.releaseReference();
			}
		}

		@Override
		public <T> T call(Callable<T> task) throws Exception {
			if (task == null) {
				throw new IllegalArgumentException("task must not be null");
			}
			begin();
			try (CommandContext.Activation activation = this.scope.context.activate()) {
				return task.call();
			}
			finally {
				this.scope.releaseReference();
			}
		}

		private void begin() {
			if (!CONSUMED.compareAndSet(this, 0, 1)) {
				throw new IllegalStateException("work token already completed; a token is single-use");
			}
			try {
				this.scope.checkUsable();
			}
			catch (RuntimeException ex) {
				// a consumed token must release its reference on every path, even when
				// the scope rejects the work before the task body runs
				this.scope.releaseReference();
				throw ex;
			}
		}

		@Override
		public boolean isValid() {
			return this.consumed == 0 && !this.scope.isInvalidated();
		}

		@Override
		public void close() {
			if (CONSUMED.compareAndSet(this, 0, 1)) {
				this.scope.releaseReference();
			}
		}

	}

}

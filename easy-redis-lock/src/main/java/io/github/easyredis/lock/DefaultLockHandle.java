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

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Default {@link LockHandle}: one reentry level of a {@link LockSession}. All semantics
 * (LIFO order, idempotent double close, fail-closed lost sessions) are enforced by the
 * owning session; this handle only tracks its own closed flag and stack level.
 *
 * @author Easy Redis contributors
 */
final class DefaultLockHandle implements LockHandle {

	private final LockSession session;

	private final int level;

	private final AtomicBoolean closed = new AtomicBoolean();

	DefaultLockHandle(LockSession session, int level) {
		this.session = session;
		this.level = level;
	}

	@Override
	public String getLockName() {
		return this.session.getLockName();
	}

	@Override
	public String getOwnerToken() {
		return this.session.getOwnerToken();
	}

	@Override
	public long getFencingToken() {
		return this.session.getFencingToken();
	}

	@Override
	public LockState getState() {
		return this.session.getState();
	}

	@Override
	public int getHoldCount() {
		return this.session.getHoldCount();
	}

	/**
	 * Return the LIFO stack level of this handle (1 = outermost).
	 * @return the level
	 */
	int getLevel() {
		return this.level;
	}

	/**
	 * Return whether this handle was already closed locally.
	 * @return {@code true} when closed
	 */
	boolean isClosed() {
		return this.closed.get();
	}

	/**
	 * Mark the handle closed without any session interaction (manager close path).
	 */
	void markClosed() {
		this.closed.set(true);
	}

	@Override
	public void close() {
		this.session.closeHandle(this);
	}

	@Override
	public String toString() {
		return "LockHandle[lock=" + getLockName() + ", level=" + this.level + ", state=" + getState() + "]";
	}

}

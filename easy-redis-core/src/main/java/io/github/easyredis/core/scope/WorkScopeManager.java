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

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.github.easyredis.core.exception.ScopeInvalidatedException;

/**
 * Owns the work scopes of one logical instance and drives the shutdown lifecycle (design
 * §14): {@link #stopAccepting() stopAccepting} closes admission of new root scopes only,
 * {@link #drain(Duration) drain} waits for every captured reference to complete and — on
 * timeout — invalidates all remaining scopes so later internal commands fail fast instead
 * of blocking shutdown forever.
 *
 * @author Easy Redis contributors
 */
public final class WorkScopeManager {

	private final String instanceName;

	private final Set<DefaultWorkScope> scopes = ConcurrentHashMap.newKeySet();

	private final AtomicLong sequence = new AtomicLong();

	private final AtomicBoolean acceptingRoots = new AtomicBoolean(true);

	private final AtomicInteger drainWaiters = new AtomicInteger();

	private final Object drainMonitor = new Object();

	/**
	 * Create the manager for one instance.
	 * @param instanceName the logical instance name
	 */
	public WorkScopeManager(String instanceName) {
		if (instanceName == null) {
			throw new IllegalArgumentException("instance name must not be null");
		}
		this.instanceName = instanceName;
	}

	/**
	 * Open a new root scope.
	 * @return the scope
	 * @throws ScopeInvalidatedException when the instance stopped accepting new work
	 */
	public EasyRedisWorkScope openScope() {
		if (!this.acceptingRoots.get()) {
			throw stopped();
		}
		DefaultWorkScope scope = new DefaultWorkScope(this.instanceName,
				this.instanceName + "-" + this.sequence.incrementAndGet(), this);
		this.scopes.add(scope);
		if (!this.acceptingRoots.get()) {
			this.scopes.remove(scope);
			throw stopped();
		}
		return scope;
	}

	private ScopeInvalidatedException stopped() {
		return new ScopeInvalidatedException(this.instanceName,
				"instance stopped accepting new work; graceful shutdown is draining");
	}

	/**
	 * Stop admitting new root scopes. Existing scopes and their tokens keep working.
	 */
	public void stopAccepting() {
		this.acceptingRoots.set(false);
	}

	/**
	 * Whether new root scopes are still admitted.
	 * @return true while accepting
	 */
	public boolean isAccepting() {
		return this.acceptingRoots.get();
	}

	/**
	 * Wait until every captured reference completes or the timeout elapses. On timeout
	 * all remaining scopes are invalidated — their tokens fail subsequent use fast.
	 * @param timeout the maximum wait
	 * @return true when all work drained, false when the timeout forced invalidation
	 */
	public boolean drain(Duration timeout) {
		if (timeout == null || timeout.isNegative()) {
			throw new IllegalArgumentException("drain timeout must not be null or negative");
		}
		long deadlineNanos = System.nanoTime() + timeout.toNanos();
		synchronized (this.drainMonitor) {
			this.drainWaiters.incrementAndGet();
			try {
				while (true) {
					long remaining = deadlineNanos - System.nanoTime();
					if (totalReferences() == 0) {
						return true;
					}
					if (remaining <= 0) {
						invalidateAll();
						return false;
					}
					try {
						long millis = remaining / 1_000_000L;
						this.drainMonitor.wait(Math.max(millis, 1L));
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						invalidateAll();
						return false;
					}
				}
			}
			finally {
				this.drainWaiters.decrementAndGet();
			}
		}
	}

	private void invalidateAll() {
		for (DefaultWorkScope scope : this.scopes) {
			scope.invalidate();
		}
	}

	/**
	 * Sum of captured, not yet released references across all scopes — the drain gauge.
	 * @return the active reference count
	 */
	public int activeReferences() {
		return totalReferences();
	}

	private int totalReferences() {
		int total = 0;
		for (DefaultWorkScope scope : this.scopes) {
			total += scope.activeReferences();
		}
		return total;
	}

	void scopeReferenceReleased(DefaultWorkScope scope) {
		if (scope.activeReferences() == 0 && !scope.isAccepting()) {
			this.scopes.remove(scope);
		}
		if (this.drainWaiters.get() == 0) {
			return;
		}
		synchronized (this.drainMonitor) {
			if (this.drainWaiters.get() > 0 && totalReferences() == 0) {
				this.drainMonitor.notifyAll();
			}
		}
	}

}

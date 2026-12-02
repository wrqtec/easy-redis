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
package io.github.easyredis.core.transport;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import io.github.easyredis.core.config.ClientResourcesSettings;

import io.lettuce.core.resource.ClientResources;

/**
 * Atomically replaceable holder for one shared {@link EasyRedisClientResources}. A
 * rebuild creates and acquires the candidate before anything is published. The old holder
 * is released only after publication, so existing connection factories keep it alive
 * until their own leases close.
 *
 * @author Easy Redis contributors
 */
public final class SharedClientResources implements AutoCloseable {

	private final Function<ClientResourcesSettings, EasyRedisClientResources> candidateFactory;

	private EasyRedisClientResources current;

	private ClientResourcesSettings currentSettings;

	private boolean closed;

	private SharedClientResources(EasyRedisClientResources initial, ClientResourcesSettings initialSettings,
			Function<ClientResourcesSettings, EasyRedisClientResources> candidateFactory) {
		this.current = Objects.requireNonNull(initial, "initial");
		this.currentSettings = Objects.requireNonNull(initialSettings, "initialSettings");
		this.candidateFactory = Objects.requireNonNull(candidateFactory, "candidateFactory");
		this.current.acquire();
	}

	/**
	 * Create a framework-owned resource holder.
	 * @param settings initial thread and shutdown settings
	 * @return shared resources with one manager reference
	 */
	public static SharedClientResources owned(ClientResourcesSettings settings) {
		return new SharedClientResources(EasyRedisClientResources.owned(settings), settings,
				EasyRedisClientResources::owned);
	}

	/**
	 * Wrap externally managed resources. An unchanged refresh never closes or replaces
	 * the supplied resources. If resource settings subsequently change, only the new
	 * candidate is framework-owned; the supplied holder remains externally managed.
	 * @param resources user-supplied resources
	 * @param settings effective settings used for change detection
	 * @return shared resources with one manager reference
	 */
	public static SharedClientResources external(ClientResources resources, ClientResourcesSettings settings) {
		return new SharedClientResources(EasyRedisClientResources.external(resources), settings,
				EasyRedisClientResources::owned);
	}

	/**
	 * Test and advanced-SPI seam with explicit candidate creation.
	 * @param initial initial reference-counted holder
	 * @param initialSettings initial settings
	 * @param candidateFactory candidate factory used by rebuilds
	 * @return shared resources with one manager reference
	 */
	public static SharedClientResources of(EasyRedisClientResources initial, ClientResourcesSettings initialSettings,
			Function<ClientResourcesSettings, EasyRedisClientResources> candidateFactory) {
		return new SharedClientResources(initial, initialSettings, candidateFactory);
	}

	/**
	 * Acquire a lease against the holder that is current at this instant.
	 * @return an independent lease; every successful call needs exactly one close
	 */
	public synchronized Lease acquire() {
		assertOpen();
		ClientResources delegate = this.current.acquire();
		return new Lease(this.current, delegate);
	}

	/**
	 * Build a candidate without changing the current holder.
	 * @param settings validated candidate settings
	 * @return a one-shot transaction which must be committed or aborted
	 */
	public synchronized PreparedRebuild prepare(ClientResourcesSettings settings) {
		assertOpen();
		Objects.requireNonNull(settings, "settings");
		EasyRedisClientResources candidate = Objects.requireNonNull(this.candidateFactory.apply(settings),
				"candidateFactory returned null");
		try {
			candidate.acquire();
			return new PreparedRebuild(this, this.current, candidate, settings);
		}
		catch (RuntimeException ex) {
			candidate.release();
			throw ex;
		}
	}

	/**
	 * Release the manager reference. Existing leases remain valid.
	 */
	public synchronized void close() {
		if (!this.closed) {
			this.closed = true;
			this.current.release();
		}
	}

	private synchronized void commit(PreparedRebuild rebuild) {
		assertOpen();
		rebuild.assertPending();
		if (this.current != rebuild.expected) {
			throw new IllegalStateException("Shared client resources changed before the rebuild was committed");
		}
		EasyRedisClientResources previous = this.current;
		this.current = rebuild.candidate;
		this.currentSettings = rebuild.settings;
		rebuild.complete();
		previous.release();
	}

	private synchronized void abort(PreparedRebuild rebuild) {
		rebuild.assertPending();
		if (this.current != rebuild.expected) {
			throw new IllegalStateException("Shared client resources changed before the rebuild was aborted");
		}
		rebuild.complete();
		rebuild.candidate.release();
	}

	private void assertOpen() {
		if (this.closed) {
			throw new IllegalStateException("Shared client resources are closed");
		}
	}

	/** A reference to one immutable resource generation. */
	public static final class Lease implements AutoCloseable {

		private final EasyRedisClientResources resources;

		private final ClientResources delegate;

		private final AtomicBoolean closed = new AtomicBoolean();

		private Lease(EasyRedisClientResources resources, ClientResources delegate) {
			this.resources = resources;
			this.delegate = delegate;
		}

		/**
		 * @return the reference-counted resources used by this lease
		 */
		public EasyRedisClientResources getResources() {
			return this.resources;
		}

		/**
		 * @return the already-acquired Lettuce delegate
		 */
		public ClientResources getDelegate() {
			return this.delegate;
		}

		@Override
		public void close() {
			if (this.closed.compareAndSet(false, true)) {
				this.resources.release();
			}
		}

	}

	/** One prepared resource replacement. */
	public static final class PreparedRebuild {

		private final SharedClientResources owner;

		private final EasyRedisClientResources expected;

		private final EasyRedisClientResources candidate;

		private final ClientResourcesSettings settings;

		private boolean complete;

		private PreparedRebuild(SharedClientResources owner, EasyRedisClientResources expected,
				EasyRedisClientResources candidate, ClientResourcesSettings settings) {
			this.owner = owner;
			this.expected = expected;
			this.candidate = candidate;
			this.settings = settings;
		}

		/** Publish the candidate and release the manager's old reference. */
		public void commit() {
			this.owner.commit(this);
		}

		/** Discard the candidate without touching the current resources. */
		public void abort() {
			this.owner.abort(this);
		}

		private void assertPending() {
			if (this.complete) {
				throw new IllegalStateException("Resource rebuild has already completed");
			}
		}

		private void complete() {
			this.complete = true;
		}

	}

}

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
package io.github.easyredis.core.scan;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

import io.lettuce.core.ScanArgs;

import io.github.easyredis.core.exception.ScanCursorInvalidatedException;

/**
 * Per-instance lifecycle registry for composite SCAN sessions. Sessions hold no
 * connections between batches; expiry is enforced lazily on every interaction against the
 * idle and absolute lifetimes ({@code idle 30s}, {@code absolute 10min} by default, never
 * unlimited), and a topology epoch change invalidates affected sessions immediately.
 * Expired sessions fail fast with {@link ScanCursorInvalidatedException} instead of
 * silently skipping keyspace.
 *
 * @author Easy Redis contributors
 */
public final class ScanManager implements AutoCloseable {

	/** Default idle lifetime of a scan session. */
	public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofSeconds(30);

	/** Default absolute lifetime of a scan session. */
	public static final Duration DEFAULT_ABSOLUTE_TIMEOUT = Duration.ofMinutes(10);

	/** Bound on remembered invalidated topology epochs, to cap memory use. */
	private static final int MAX_REMEMBERED_INVALIDATED_EPOCHS = 128;

	private final String instanceName;

	private final Duration idleTimeout;

	private final Duration absoluteTimeout;

	private final Set<ScanSession> sessions = new LinkedHashSet<>();

	private final Set<Long> invalidatedEpochs = new LinkedHashSet<>();

	private boolean closed;

	public ScanManager(String instanceName) {
		this(instanceName, DEFAULT_IDLE_TIMEOUT, DEFAULT_ABSOLUTE_TIMEOUT);
	}

	public ScanManager(String instanceName, Duration idleTimeout, Duration absoluteTimeout) {
		if (instanceName == null || instanceName.isEmpty()) {
			throw new IllegalArgumentException("instanceName must not be empty");
		}
		if (idleTimeout == null || idleTimeout.isZero() || idleTimeout.isNegative()) {
			throw new IllegalArgumentException("idleTimeout must be a positive duration");
		}
		if (absoluteTimeout == null || absoluteTimeout.isZero() || absoluteTimeout.isNegative()) {
			throw new IllegalArgumentException("absoluteTimeout must be a positive duration");
		}
		if (idleTimeout.compareTo(absoluteTimeout) >= 0) {
			throw new IllegalArgumentException("idleTimeout must be smaller than absoluteTimeout");
		}
		this.instanceName = instanceName;
		this.idleTimeout = idleTimeout;
		this.absoluteTimeout = absoluteTimeout;
	}

	public String getInstanceName() {
		return this.instanceName;
	}

	public Duration getIdleTimeout() {
		return this.idleTimeout;
	}

	public Duration getAbsoluteTimeout() {
		return this.absoluteTimeout;
	}

	/**
	 * Open a fresh session scanning all master nodes.
	 * @param cursor the initial composite cursor
	 * @param fetcher node batch fetcher invoked per SCAN batch
	 * @return the session
	 */
	public synchronized ScanSession open(CompositeScanCursor cursor, ScanSession.NodeBatchFetcher fetcher) {
		return openSession(cursor, fetcher, null);
	}

	/**
	 * Open a fresh session with explicit scan arguments (MATCH/COUNT).
	 * @param cursor the initial composite cursor
	 * @param fetcher node batch fetcher invoked per SCAN batch
	 * @param args the scan arguments; { null} uses the default batch hint
	 * @return the session
	 */
	public synchronized ScanSession open(CompositeScanCursor cursor, ScanSession.NodeBatchFetcher fetcher,
			ScanArgs args) {
		return openSession(cursor, fetcher, args);
	}

	/**
	 * Resume a session from a previously returned cursor snapshot. The cursor must still
	 * be valid; a stale or unknown cursor fails fast, never silently restarts over
	 * partial keyspace.
	 * @param cursor the cursor snapshot to resume from
	 * @param fetcher node batch fetcher invoked per SCAN batch
	 * @return the resumed session
	 */
	public synchronized ScanSession resume(CompositeScanCursor cursor, ScanSession.NodeBatchFetcher fetcher) {
		return openSession(cursor.copy(), fetcher, null);
	}

	private ScanSession openSession(CompositeScanCursor cursor, ScanSession.NodeBatchFetcher fetcher, ScanArgs args) {
		if (this.closed) {
			throw new IllegalStateException("scan manager for instance '" + this.instanceName + "' is closed");
		}
		if (cursor == null) {
			throw new IllegalArgumentException("cursor must not be null");
		}
		if (fetcher == null) {
			throw new IllegalArgumentException("fetcher must not be null");
		}
		ScanSession session = new ScanSession(this, cursor, fetcher, args);
		this.sessions.add(session);
		return session;
	}

	/**
	 * Invalidate every open session whose cursor still sits on the given topology epoch
	 * and remember the epoch as superseded, so resuming a cursor pinned to it is rejected
	 * even if a later topology happens to fingerprint identically. Subsequent use of
	 * those sessions fails fast with {@link ScanCursorInvalidatedException}.
	 * @param supersededEpoch the epoch replaced by a newer topology
	 */
	public synchronized void invalidateEpoch(long supersededEpoch) {
		rememberInvalidated(supersededEpoch);
		for (ScanSession session : this.sessions) {
			if (session.getTopologyEpoch() == supersededEpoch) {
				session.invalidate("cluster topology epoch " + supersededEpoch + " changed; restart the scan");
			}
		}
	}

	/**
	 * Whether the given topology epoch was explicitly invalidated by
	 * {@link #invalidateEpoch(long) invalidateEpoch} and must no longer be resumed.
	 * @param epoch the topology epoch to check
	 * @return {@code true} when the epoch is known to be superseded
	 */
	public synchronized boolean isEpochInvalidated(long epoch) {
		return this.invalidatedEpochs.contains(epoch);
	}

	private void rememberInvalidated(long epoch) {
		this.invalidatedEpochs.add(epoch);
		if (this.invalidatedEpochs.size() > MAX_REMEMBERED_INVALIDATED_EPOCHS) {
			Iterator<Long> eldest = this.invalidatedEpochs.iterator();
			eldest.next();
			eldest.remove();
		}
	}

	/**
	 * Number of sessions currently tracked, for the session gauge.
	 * @return active session count
	 */
	public synchronized int activeSessions() {
		return this.sessions.size();
	}

	synchronized void deregister(ScanSession session) {
		this.sessions.remove(session);
	}

	void checkUsable(ScanSession session, long lastAccessNanos, long openedNanos) {
		synchronized (this) {
			if (this.closed) {
				throw new ScanCursorInvalidatedException(this.instanceName,
						"scan manager closed; restart the scan with a fresh cursor");
			}
		}
		long now = System.nanoTime();
		if (now - lastAccessNanos > this.idleTimeout.toNanos()) {
			session.invalidate("scan cursor idle for more than " + this.idleTimeout + "; restart the scan");
		}
		if (now - openedNanos > this.absoluteTimeout.toNanos()) {
			session.invalidate(
					"scan cursor exceeded its absolute lifetime of " + this.absoluteTimeout + "; restart the scan");
		}
	}

	/**
	 * Invalidate all open sessions and stop accepting new ones. Idempotent.
	 */
	@Override
	public synchronized void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		for (ScanSession session : this.sessions) {
			session.invalidate("scan manager closed");
		}
		this.sessions.clear();
	}

}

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
package io.github.easyredis.core.ops;

import io.github.easyredis.core.admin.ScanRequest;
import io.github.easyredis.core.scan.CompositeScanCursor;
import io.github.easyredis.core.scan.ScanSession;

/**
 * Cursor-based keyspace scanning. This is the only way to enumerate keys; {@code KEYS} is
 * never offered because it blocks the server. Returned keys are logical keys with the
 * instance key prefix already decoded; the match pattern is encoded with the instance key
 * prefix before it is sent to the server.
 * <p>
 * On a cluster the scan fans out to every master node sequentially behind a
 * {@link CompositeScanCursor}: duplicates are possible when keys migrate between nodes,
 * and replicas are never scanned. A session expires after the idle (default 30 seconds)
 * or absolute (default 10 minutes) lifetime and must be restarted from the last
 * {@link ScanSession#cursor() cursor} snapshot through
 * {@link #resume(CompositeScanCursor) resume}; a session never silently restarts over
 * partial keyspace. When the cluster topology changes, open sessions of the superseded
 * epoch are invalidated through {@link #invalidateEpoch(long) invalidateEpoch} and fail
 * fast.
 *
 * @author Easy Redis contributors
 */
public interface ScanOps {

	/**
	 * Open a fresh scan over the whole keyspace (or the match pattern subset).
	 * @param request scan options (match pattern, batch hint); never {@code null}
	 * @return a session iterating logical keys; close it to release it early
	 */
	ScanSession scan(ScanRequest request);

	/**
	 * Resume a scan from a cursor snapshot taken from a previous session. The snapshot
	 * pins the topology epoch; resuming across a topology change fails fast with
	 * {@link io.github.easyredis.core.exception.StaleScanCursorException} instead of
	 * skipping keyspace.
	 * @param cursor the snapshot from {@link ScanSession#cursor() cursor}
	 * @return the resumed session
	 */
	ScanSession resume(CompositeScanCursor cursor);

	/**
	 * Invalidate every open session still pinned to the given topology epoch. Called by
	 * the instance infrastructure when a topology refresh observes a change.
	 * @param supersededEpoch the epoch replaced by a newer topology
	 */
	void invalidateEpoch(long supersededEpoch);

	/**
	 * Current number of open sessions, for observability.
	 * @return active session count
	 */
	int activeSessions();

}

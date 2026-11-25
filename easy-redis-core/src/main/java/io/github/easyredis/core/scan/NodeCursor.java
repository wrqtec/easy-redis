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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Per-node position inside a {@link CompositeScanCursor}: the owning master node id, the
 * slot range covered at open time and the current Redis SCAN cursor. Mutable only in
 * {@code cursor}/{@code finished}; the identity fields never change.
 *
 * @author Easy Redis contributors
 */
public final class NodeCursor {

	/** Cursor value Redis returns when the iteration on a node is complete. */
	static final String FINISHED_CURSOR = "0";

	private final String nodeId;

	private final List<Integer> slots;

	private String cursor = FINISHED_CURSOR;

	private boolean finished;

	/**
	 * Create a fresh cursor for one master node.
	 * @param nodeId the cluster node id
	 * @param slots the slots the node owned when the cursor was created
	 */
	public NodeCursor(String nodeId, List<Integer> slots) {
		if (nodeId == null || nodeId.isEmpty()) {
			throw new IllegalArgumentException("nodeId must not be empty");
		}
		if (slots == null) {
			throw new IllegalArgumentException("slots must not be null");
		}
		this.nodeId = nodeId;
		this.slots = Collections.unmodifiableList(new ArrayList<>(slots));
	}

	public String getNodeId() {
		return this.nodeId;
	}

	/**
	 * Slots the node owned when this cursor was created, for diagnostics and topology
	 * change detection.
	 * @return the slot range
	 */
	public List<Integer> getSlots() {
		return this.slots;
	}

	/**
	 * Current Redis SCAN cursor value for this node.
	 * @return the cursor value
	 */
	public String getCursor() {
		return this.cursor;
	}

	/**
	 * Whether iteration on this node is complete.
	 * @return {@code true} when finished
	 */
	public boolean isFinished() {
		return this.finished;
	}

	void advance(String nextCursor) {
		if (nextCursor == null || nextCursor.isEmpty()) {
			throw new IllegalArgumentException("next cursor must not be empty");
		}
		this.cursor = nextCursor;
		this.finished = FINISHED_CURSOR.equals(nextCursor);
	}

	NodeCursor copy() {
		NodeCursor copy = new NodeCursor(this.nodeId, this.slots);
		copy.cursor = this.cursor;
		copy.finished = this.finished;
		return copy;
	}

	@Override
	public String toString() {
		return "NodeCursor{nodeId=" + this.nodeId + ", cursor=" + this.cursor + ", finished=" + this.finished + "}";
	}

}

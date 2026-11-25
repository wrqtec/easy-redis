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
 * Cluster-wide composite SCAN cursor: the topology epoch at creation plus one
 * {@link NodeCursor} per master node. Duplicates are allowed (resharding may move keys);
 * scanning only covers master nodes; a topology epoch change invalidates the cursor
 * instead of silently skipping nodes.
 *
 * @author Easy Redis contributors
 */
public final class CompositeScanCursor {

	private final long topologyEpoch;

	private final List<NodeCursor> nodes;

	private final int currentNodeIndex;

	/**
	 * Create a fresh composite cursor over all master nodes of the given topology epoch.
	 * @param topologyEpoch the topology epoch
	 * @param nodes the master node cursors
	 */
	public CompositeScanCursor(long topologyEpoch, List<NodeCursor> nodes) {
		this(topologyEpoch, nodes, 0);
	}

	private CompositeScanCursor(long topologyEpoch, List<NodeCursor> nodes, int currentNodeIndex) {
		if (nodes == null || nodes.isEmpty()) {
			throw new IllegalArgumentException("at least one node cursor is required");
		}
		this.topologyEpoch = topologyEpoch;
		this.nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
		this.currentNodeIndex = currentNodeIndex;
	}

	public long getTopologyEpoch() {
		return this.topologyEpoch;
	}

	public List<NodeCursor> getNodes() {
		return this.nodes;
	}

	/**
	 * Index of the first unfinished node, or the node count when exhausted.
	 * @return the current node index
	 */
	public int getCurrentNodeIndex() {
		int index = 0;
		while (index < this.nodes.size() && this.nodes.get(index).isFinished()) {
			index++;
		}
		return index;
	}

	/**
	 * Whether iteration over all nodes is complete.
	 * @return {@code true} when exhausted
	 */
	public boolean isExhausted() {
		for (NodeCursor node : this.nodes) {
			if (!node.isFinished()) {
				return false;
			}
		}
		return true;
	}

	CompositeScanCursor copy() {
		List<NodeCursor> copies = new ArrayList<>(this.nodes.size());
		for (NodeCursor node : this.nodes) {
			copies.add(node.copy());
		}
		return new CompositeScanCursor(this.topologyEpoch, copies, getCurrentNodeIndex());
	}

	@Override
	public String toString() {
		return "CompositeScanCursor{epoch=" + this.topologyEpoch + ", node=" + getCurrentNodeIndex() + "/"
				+ this.nodes.size() + ", exhausted=" + isExhausted() + "}";
	}

}

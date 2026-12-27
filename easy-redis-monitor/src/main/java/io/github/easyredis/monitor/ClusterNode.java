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
package io.github.easyredis.monitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One allow-listed row from CLUSTER NODES. */
public final class ClusterNode {

	private final String id;

	private final String host;

	private final int port;

	private final List<String> flags;

	private final String masterId;

	private final String linkState;

	private final List<String> slots;

	ClusterNode(String id, String host, int port, List<String> flags, String masterId, String linkState,
			List<String> slots) {
		this.id = id;
		this.host = host;
		this.port = port;
		this.flags = Collections.unmodifiableList(new ArrayList<>(flags));
		this.masterId = masterId;
		this.linkState = linkState;
		this.slots = Collections.unmodifiableList(new ArrayList<>(slots));
	}

	public String getId() {
		return this.id;
	}

	public String getHost() {
		return this.host;
	}

	public int getPort() {
		return this.port;
	}

	public List<String> getFlags() {
		return this.flags;
	}

	public String getMasterId() {
		return this.masterId;
	}

	public String getLinkState() {
		return this.linkState;
	}

	public List<String> getSlots() {
		return this.slots;
	}

}

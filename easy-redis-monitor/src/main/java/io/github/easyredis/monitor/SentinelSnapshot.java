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

/** Read-only Sentinel view with no arbitrary command response retained. */
public final class SentinelSnapshot {

	private final List<SentinelNode> masters;

	private final List<SentinelNode> replicas;

	private final List<SentinelNode> sentinels;

	SentinelSnapshot(List<SentinelNode> masters, List<SentinelNode> replicas, List<SentinelNode> sentinels) {
		this.masters = Collections.unmodifiableList(new ArrayList<>(masters));
		this.replicas = Collections.unmodifiableList(new ArrayList<>(replicas));
		this.sentinels = Collections.unmodifiableList(new ArrayList<>(sentinels));
	}

	public List<SentinelNode> getMasters() {
		return this.masters;
	}

	public List<SentinelNode> getReplicas() {
		return this.replicas;
	}

	public List<SentinelNode> getSentinels() {
		return this.sentinels;
	}

}

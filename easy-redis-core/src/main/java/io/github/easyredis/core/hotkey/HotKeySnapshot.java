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
package io.github.easyredis.core.hotkey;

import java.util.Collections;
import java.util.List;

/** Immutable hot-key window snapshot. @author Easy Redis contributors */
public final class HotKeySnapshot {

	private static final HotKeySnapshot EMPTY = new HotKeySnapshot(0, 0, 0, 0, 0, 0,
			Collections.<HotKeyEntry>emptyList());

	private final long windowStartMillis;

	private final long windowEndMillis;

	private final long commandsTotal;

	private final long sampledTotal;

	private final long droppedSamplesTotal;

	private final int trackedKeys;

	private final List<HotKeyEntry> topKeys;

	HotKeySnapshot(long windowStartMillis, long windowEndMillis, long commandsTotal, long sampledTotal,
			long droppedSamplesTotal, int trackedKeys, List<HotKeyEntry> topKeys) {
		this.windowStartMillis = windowStartMillis;
		this.windowEndMillis = windowEndMillis;
		this.commandsTotal = commandsTotal;
		this.sampledTotal = sampledTotal;
		this.droppedSamplesTotal = droppedSamplesTotal;
		this.trackedKeys = trackedKeys;
		this.topKeys = topKeys;
	}

	static HotKeySnapshot empty(long nowMillis) {
		if (nowMillis == 0) {
			return EMPTY;
		}
		return new HotKeySnapshot(nowMillis, nowMillis, 0, 0, 0, 0, Collections.<HotKeyEntry>emptyList());
	}

	/**
	 * @return inclusive approximate window start, or capture time when empty
	 */
	public long getWindowStartMillis() {
		return this.windowStartMillis;
	}

	/**
	 * @return snapshot capture time
	 */
	public long getWindowEndMillis() {
		return this.windowEndMillis;
	}

	/**
	 * @return cumulative keyed-command observations since detector creation
	 */
	public long getCommandsTotal() {
		return this.commandsTotal;
	}

	/**
	 * @return cumulative sampled observations since detector creation
	 */
	public long getSampledTotal() {
		return this.sampledTotal;
	}

	/**
	 * @return cumulative samples rejected because a time bucket reached its key bound
	 */
	public long getDroppedSamplesTotal() {
		return this.droppedSamplesTotal;
	}

	/**
	 * @return distinct HMAC identities retained in the active sliding window
	 */
	public int getTrackedKeys() {
		return this.trackedKeys;
	}

	/**
	 * @return immutable descending TopN list, containing HMAC identities only
	 */
	public List<HotKeyEntry> getTopKeys() {
		return this.topKeys;
	}

	/**
	 * @return sampled/commands since detector creation, or zero without observations
	 */
	public double getEffectiveSampleRate() {
		return (this.commandsTotal == 0) ? 0 : (double) this.sampledTotal / this.commandsTotal;
	}

}

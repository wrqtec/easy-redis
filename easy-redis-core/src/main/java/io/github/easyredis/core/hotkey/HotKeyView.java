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

/**
 * Read-only governance entry for approximate hot-key observations. Implementations never
 * expose raw keys or use a key as a metric tag.
 *
 * @author Easy Redis contributors
 */
public interface HotKeyView {

	/**
	 * @return whether this view currently accepts observations
	 */
	boolean isEnabled();

	/**
	 * @return cumulative commands considered by this detector
	 */
	long commandCount();

	/**
	 * @return cumulative sampled commands, including known-key updates
	 */
	long sampledCount();

	/**
	 * @return sampled keys rejected by the bounded capacity of a time bucket
	 */
	long droppedCount();

	/**
	 * @return distinct HMAC identities retained in the active window
	 */
	long trackedKeyCount();

	/**
	 * Take an approximate point-in-time view of the sliding window. This method is
	 * intended for governance polling, not for the command hot path.
	 * @return immutable snapshot containing HMAC identities only
	 */
	HotKeySnapshot snapshot();

	/**
	 * @return a disabled view with empty snapshots
	 */
	static HotKeyView disabled() {
		return DisabledHotKeyView.INSTANCE;
	}

}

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

import java.time.Duration;
import java.util.Objects;

/**
 * Result of {@link KeyOps#timeToLive(String) timeToLive}. Distinguishes the three cases
 * Redis reports through {@code PTTL}: the key does not exist ({@code -2}), the key exists
 * but has no expiration ({@code -1}), and the key expires after a known remaining
 * duration. The two negative sentinels must never be conflated: treating "persistent" as
 * "missing" (or vice versa) leads callers to delete live data or to leak permanent keys.
 *
 * <p>
 * Instances are immutable and created through the static factories only.
 *
 * @author Easy Redis contributors
 */
public final class KeyTtl {

	private static final KeyTtl MISSING = new KeyTtl(State.MISSING, null);

	private static final KeyTtl PERSISTENT = new KeyTtl(State.PERSISTENT, null);

	/**
	 * The three TTL states a key can be in.
	 */
	public enum State {

		/**
		 * The key does not exist.
		 */
		MISSING,

		/**
		 * The key exists and has no expiration set.
		 */
		PERSISTENT,

		/**
		 * The key exists and expires after {@link KeyTtl#getTtl() getTtl}.
		 */
		EXPIRING

	}

	private final State state;

	private final Duration ttl;

	private KeyTtl(State state, Duration ttl) {
		this.state = state;
		this.ttl = ttl;
	}

	/**
	 * @return the shared instance for a key that does not exist
	 */
	public static KeyTtl missing() {
		return MISSING;
	}

	/**
	 * @return the shared instance for a key that exists without an expiration
	 */
	public static KeyTtl persistent() {
		return PERSISTENT;
	}

	/**
	 * @param ttl the remaining time to live; must be positive
	 * @return an instance for a key that expires after {@code ttl}
	 */
	public static KeyTtl expiring(Duration ttl) {
		if (ttl == null || ttl.isZero() || ttl.isNegative()) {
			throw new IllegalArgumentException("ttl must be a positive duration");
		}
		return new KeyTtl(State.EXPIRING, ttl);
	}

	/**
	 * @return the state of the key, never {@code null}
	 */
	public State getState() {
		return this.state;
	}

	/**
	 * @return {@code true} when the key does not exist
	 */
	public boolean isMissing() {
		return this.state == State.MISSING;
	}

	/**
	 * @return {@code true} when the key exists but has no expiration
	 */
	public boolean isPersistent() {
		return this.state == State.PERSISTENT;
	}

	/**
	 * @return {@code true} when the key expires after a known remaining duration
	 */
	public boolean isExpiring() {
		return this.state == State.EXPIRING;
	}

	/**
	 * @return the remaining time to live when {@link #isExpiring() isExpiring}, otherwise
	 * {@code null}
	 */
	public Duration getTtl() {
		return this.ttl;
	}

	@Override
	public boolean equals(Object other) {
		if (this == other) {
			return true;
		}
		if (!(other instanceof KeyTtl)) {
			return false;
		}
		KeyTtl that = (KeyTtl) other;
		return this.state == that.state && Objects.equals(this.ttl, that.ttl);
	}

	@Override
	public int hashCode() {
		return Objects.hash(this.state, this.ttl);
	}

	@Override
	public String toString() {
		return (this.state == State.EXPIRING) ? "KeyTtl[EXPIRING ttl=" + this.ttl + "]" : "KeyTtl[" + this.state + "]";
	}

}

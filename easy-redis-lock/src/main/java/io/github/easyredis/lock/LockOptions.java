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
package io.github.easyredis.lock;

import java.time.Duration;

/**
 * Immutable per-acquisition options: lease mode and fencing (design section 11.1).
 *
 * <p>
 * Two lease modes exist:
 * <ul>
 * <li><b>Watchdog mode</b> (default, {@link #defaults() defaults}): the shared watchdog
 * renews the lock at lease/3 while the session is held; a renewal failure or lost
 * ownership moves the session to {@link LockState#LOST LOST} immediately.</li>
 * <li><b>Fixed lease mode</b> ({@link #fixedLease(Duration) fixedLease}): no renewal; the
 * session moves to {@link LockState#LOST LOST} when the local monotonic deadline
 * ({@code System.nanoTime()}-based) passes.</li>
 * </ul>
 * Fencing is an explicit opt-in: when enabled, the acquire script atomically INCRs a
 * persistent counter on the same hash tag only when the lock hash is first created, and
 * the resulting fencing token is stored in the hash and returned to every nested handle.
 * The protected resource must atomically reject generations at or below the maximum it
 * has already seen.
 *
 * <p>
 * Instances are immutable and thread-safe.
 *
 * @author Easy Redis contributors
 */
public final class LockOptions {

	private static final LockOptions DEFAULTS = new LockOptions(null, false);

	private final Duration leaseTime;

	private final boolean fencingEnabled;

	private LockOptions(Duration leaseTime, boolean fencingEnabled) {
		this.leaseTime = leaseTime;
		this.fencingEnabled = fencingEnabled;
	}

	/**
	 * Return the default options: watchdog-managed lease (from {@link LockSettings}) and
	 * no fencing.
	 * @return the default options
	 */
	public static LockOptions defaults() {
		return DEFAULTS;
	}

	/**
	 * Return watchdog-mode options with fencing enabled. The fencing token is generated
	 * atomically inside the acquire script when the lock hash is first created.
	 * @return fencing-enabled watchdog-mode options
	 */
	public static LockOptions fencing() {
		return new LockOptions(null, true);
	}

	/**
	 * Return fixed-lease options without fencing. No watchdog renewal runs; the session
	 * expires to {@link LockState#LOST LOST} at the local monotonic deadline.
	 * @param leaseTime the fixed lease, must be positive
	 * @return fixed-lease options
	 */
	public static LockOptions fixedLease(Duration leaseTime) {
		return new LockOptions(requirePositive(leaseTime), false);
	}

	/**
	 * Return a copy of these options with fencing enabled.
	 * @return fencing-enabled copy
	 */
	public LockOptions withFencing() {
		return new LockOptions(this.leaseTime, true);
	}

	/**
	 * Return a copy of these options with a fixed lease (disables watchdog renewal).
	 * @param leaseTime the fixed lease, must be positive
	 * @return fixed-lease copy
	 */
	public LockOptions withLeaseTime(Duration leaseTime) {
		return new LockOptions(requirePositive(leaseTime), this.fencingEnabled);
	}

	private static Duration requirePositive(Duration leaseTime) {
		if (leaseTime == null || leaseTime.isZero() || leaseTime.isNegative()) {
			throw new IllegalArgumentException("leaseTime must be a positive duration");
		}
		return leaseTime;
	}

	/**
	 * Return the fixed lease, or {@code null} for watchdog mode.
	 * @return the fixed lease or {@code null}
	 */
	public Duration getLeaseTime() {
		return this.leaseTime;
	}

	/**
	 * Return whether the fencing token is requested.
	 * @return {@code true} when fencing is enabled
	 */
	public boolean isFencingEnabled() {
		return this.fencingEnabled;
	}

	@Override
	public String toString() {
		return "LockOptions[leaseTime=" + this.leaseTime + ", fencing=" + this.fencingEnabled + "]";
	}

}

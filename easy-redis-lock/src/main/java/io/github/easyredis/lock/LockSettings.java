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
 * Immutable configuration of an {@link EasyRedisLock} manager: watchdog lease and renewal
 * cadence, bounded session and waiter budgets, Pub/Sub-loss recheck interval, and Redis
 * TIME drift tolerance (design section 11.1).
 *
 * <p>
 * Instances are immutable and thread-safe; use {@link #builder() builder} to customize.
 *
 * @author Easy Redis contributors
 */
public final class LockSettings {

	/**
	 * Default watchdog lease: 30 seconds (design section 11.1).
	 */
	public static final Duration DEFAULT_LEASE_TIME = Duration.ofSeconds(30);

	/**
	 * Default renewal interval: 10 seconds, one third of the default lease.
	 */
	public static final Duration DEFAULT_RENEWAL_INTERVAL = Duration.ofSeconds(10);

	/**
	 * Default maximum number of live sessions tracked by one manager: 10,000.
	 */
	public static final int DEFAULT_MAX_SESSIONS = 10_000;

	/**
	 * Default maximum number of threads concurrently waiting per manager: 1,000.
	 */
	public static final int DEFAULT_MAX_WAITERS = 1_000;

	/**
	 * Default periodic re-check interval used as the Pub/Sub-loss fallback: 1 second.
	 */
	public static final Duration DEFAULT_RECHECK_INTERVAL = Duration.ofSeconds(1);

	/**
	 * Default server-time backward tolerance before a clock drift event is raised: 1
	 * second.
	 */
	public static final Duration DEFAULT_CLOCK_DRIFT_TOLERANCE = Duration.ofSeconds(1);

	private static final LockSettings DEFAULTS = builder().build();

	private final Duration leaseTime;

	private final Duration renewalInterval;

	private final int maxSessions;

	private final int maxWaiters;

	private final Duration recheckInterval;

	private final Duration clockDriftTolerance;

	private LockSettings(Builder builder) {
		this.leaseTime = builder.leaseTime;
		this.renewalInterval = builder.renewalInterval;
		this.maxSessions = builder.maxSessions;
		this.maxWaiters = builder.maxWaiters;
		this.recheckInterval = builder.recheckInterval;
		this.clockDriftTolerance = builder.clockDriftTolerance;
		if (this.leaseTime.isZero() || this.leaseTime.isNegative()) {
			throw new IllegalArgumentException("leaseTime must be positive");
		}
		if (this.renewalInterval.isZero() || this.renewalInterval.isNegative()
				|| this.renewalInterval.compareTo(this.leaseTime) >= 0) {
			throw new IllegalArgumentException("renewalInterval must be positive and shorter than leaseTime");
		}
		if (this.maxSessions <= 0) {
			throw new IllegalArgumentException("maxSessions must be positive");
		}
		if (this.maxWaiters <= 0) {
			throw new IllegalArgumentException("maxWaiters must be positive");
		}
		if (this.recheckInterval.isZero() || this.recheckInterval.isNegative()) {
			throw new IllegalArgumentException("recheckInterval must be positive");
		}
		if (this.clockDriftTolerance.isNegative()) {
			throw new IllegalArgumentException("clockDriftTolerance must not be negative");
		}
	}

	/**
	 * Return the default settings (30s lease, 10s renewal, 10k sessions, 1k waiters).
	 * @return the default settings
	 */
	public static LockSettings defaults() {
		return DEFAULTS;
	}

	/**
	 * Return a new builder initialized with the default values.
	 * @return a builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Return the watchdog-mode lease applied when {@link LockOptions} has no fixed lease.
	 * @return the watchdog lease
	 */
	public Duration getLeaseTime() {
		return this.leaseTime;
	}

	/**
	 * Return the watchdog renewal interval (design default: lease/3).
	 * @return the renewal interval
	 */
	public Duration getRenewalInterval() {
		return this.renewalInterval;
	}

	/**
	 * Return the maximum number of live sessions this manager tracks.
	 * @return the session budget
	 */
	public int getMaxSessions() {
		return this.maxSessions;
	}

	/**
	 * Return the maximum number of concurrently waiting threads.
	 * @return the waiter budget
	 */
	public int getMaxWaiters() {
		return this.maxWaiters;
	}

	/**
	 * Return the periodic re-check interval used as the Pub/Sub-loss fallback while
	 * waiting.
	 * @return the recheck interval
	 */
	public Duration getRecheckInterval() {
		return this.recheckInterval;
	}

	/**
	 * Return how far server time may move backwards between two script responses before a
	 * clock drift event is raised.
	 * @return the drift tolerance
	 */
	public Duration getClockDriftTolerance() {
		return this.clockDriftTolerance;
	}

	/**
	 * Builder for {@link LockSettings}.
	 */
	public static final class Builder {

		private Duration leaseTime = DEFAULT_LEASE_TIME;

		private Duration renewalInterval = DEFAULT_RENEWAL_INTERVAL;

		private int maxSessions = DEFAULT_MAX_SESSIONS;

		private int maxWaiters = DEFAULT_MAX_WAITERS;

		private Duration recheckInterval = DEFAULT_RECHECK_INTERVAL;

		private Duration clockDriftTolerance = DEFAULT_CLOCK_DRIFT_TOLERANCE;

		private Builder() {
		}

		/**
		 * Set the watchdog-mode lease.
		 * @param leaseTime the lease
		 * @return this builder
		 */
		public Builder leaseTime(Duration leaseTime) {
			if (leaseTime == null) {
				throw new IllegalArgumentException("leaseTime must not be null");
			}
			this.leaseTime = leaseTime;
			return this;
		}

		/**
		 * Set the watchdog renewal interval.
		 * @param renewalInterval the renewal interval
		 * @return this builder
		 */
		public Builder renewalInterval(Duration renewalInterval) {
			if (renewalInterval == null) {
				throw new IllegalArgumentException("renewalInterval must not be null");
			}
			this.renewalInterval = renewalInterval;
			return this;
		}

		/**
		 * Set the maximum number of live sessions.
		 * @param maxSessions the session budget
		 * @return this builder
		 */
		public Builder maxSessions(int maxSessions) {
			this.maxSessions = maxSessions;
			return this;
		}

		/**
		 * Set the maximum number of concurrently waiting threads.
		 * @param maxWaiters the waiter budget
		 * @return this builder
		 */
		public Builder maxWaiters(int maxWaiters) {
			this.maxWaiters = maxWaiters;
			return this;
		}

		/**
		 * Set the periodic re-check interval used as the Pub/Sub-loss fallback.
		 * @param recheckInterval the recheck interval
		 * @return this builder
		 */
		public Builder recheckInterval(Duration recheckInterval) {
			if (recheckInterval == null) {
				throw new IllegalArgumentException("recheckInterval must not be null");
			}
			this.recheckInterval = recheckInterval;
			return this;
		}

		/**
		 * Set the server-time backward tolerance for clock drift detection.
		 * @param clockDriftTolerance the tolerance
		 * @return this builder
		 */
		public Builder clockDriftTolerance(Duration clockDriftTolerance) {
			if (clockDriftTolerance == null) {
				throw new IllegalArgumentException("clockDriftTolerance must not be null");
			}
			this.clockDriftTolerance = clockDriftTolerance;
			return this;
		}

		/**
		 * Build the immutable settings.
		 * @return the settings
		 */
		public LockSettings build() {
			return new LockSettings(this);
		}

	}

}

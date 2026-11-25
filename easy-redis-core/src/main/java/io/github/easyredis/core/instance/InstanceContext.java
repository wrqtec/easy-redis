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
package io.github.easyredis.core.instance;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;

/**
 * Runtime context of one logical Redis instance: its immutable configuration, its
 * lifecycle state and the connection generation counter. A new generation starts on every
 * connection rebuild; resources of older generations are retired asynchronously and
 * bounded, so reconnect storms cannot leak connections.
 *
 * @author Easy Redis contributors
 */
public final class InstanceContext {

	/**
	 * Lifecycle state of an instance.
	 */
	public enum State {

		/**
		 * Created, transport not yet started.
		 */
		NEW,

		/**
		 * Transport up, serving traffic.
		 */
		RUNNING,

		/**
		 * Serving with known impairment (e.g. replica set incomplete, refresh lagging).
		 */
		DEGRADED,

		/**
		 * Graceful stop in progress: rejecting new work, draining in-flight.
		 */
		CLOSING,

		/**
		 * Fully stopped, resources released, credentials wiped.
		 */
		CLOSED

	}

	private final EasyRedisInstanceConfig config;

	private final AtomicReference<State> state = new AtomicReference<>(State.NEW);

	private final AtomicLong generation = new AtomicLong();

	private final AtomicInteger consecutiveConnectFailures = new AtomicInteger();

	InstanceContext(EasyRedisInstanceConfig config) {
		this.config = config;
	}

	/**
	 * Return the immutable instance configuration.
	 * @return the config
	 */
	public EasyRedisInstanceConfig getConfig() {
		return this.config;
	}

	/**
	 * Return the instance name.
	 * @return the name
	 */
	public String getName() {
		return this.config.getName();
	}

	/**
	 * Return the current lifecycle state.
	 * @return the state
	 */
	public State getState() {
		return this.state.get();
	}

	/**
	 * Transition the state if it currently matches the expectation.
	 * @param expect the expected current state
	 * @param next the target state
	 * @return {@code true} when the transition happened
	 */
	public boolean transition(State expect, State next) {
		return this.state.compareAndSet(expect, next);
	}

	/**
	 * Return the current connection generation. Incremented on every connection rebuild;
	 * callers pin long-lived work (SCAN cursors) to a generation so cross-generation
	 * resources are never reused.
	 * @return the generation number, starting at 0
	 */
	public long getGeneration() {
		return this.generation.get();
	}

	/**
	 * Start a new connection generation.
	 * @return the new generation number
	 */
	public long nextGeneration() {
		return this.generation.incrementAndGet();
	}

	/**
	 * Record a failed connection (re)establishment attempt.
	 * @return the number of consecutive failures
	 */
	public int recordConnectFailure() {
		return this.consecutiveConnectFailures.incrementAndGet();
	}

	/**
	 * Reset the consecutive connect failure counter after a successful connect.
	 */
	public void resetConnectFailures() {
		this.consecutiveConnectFailures.set(0);
	}

	/**
	 * Return the number of consecutive failed connect attempts.
	 * @return consecutive failures
	 */
	public int getConsecutiveConnectFailures() {
		return this.consecutiveConnectFailures.get();
	}

	@Override
	public String toString() {
		return "InstanceContext[name=" + getName() + ", state=" + getState() + ", generation=" + getGeneration() + ']';
	}

}

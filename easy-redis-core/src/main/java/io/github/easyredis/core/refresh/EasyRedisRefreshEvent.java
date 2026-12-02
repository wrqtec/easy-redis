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
package io.github.easyredis.core.refresh;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;

/**
 * Immutable result notification for one refresh attempt. Sequences are assigned under the
 * refresh transaction lock and therefore have a total order.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisRefreshEvent {

	/** Outcome of the refresh attempt. */
	public enum Status {

		UPDATED, UNCHANGED, FAILED

	}

	private final long sequence;

	private final Instant timestamp;

	private final Status status;

	private final EasyRedisRegistryConfig previous;

	private final EasyRedisRegistryConfig current;

	private final Set<String> changedKeys;

	private final String failureType;

	private final String failureMessage;

	EasyRedisRefreshEvent(long sequence, Status status, EasyRedisRegistryConfig previous,
			EasyRedisRegistryConfig current, Set<String> changedKeys, Throwable failure) {
		this.sequence = sequence;
		this.timestamp = Instant.now();
		this.status = status;
		this.previous = previous;
		this.current = current;
		this.changedKeys = Collections.unmodifiableSet(new LinkedHashSet<>(changedKeys));
		this.failureType = (failure != null) ? failure.getClass().getName() : null;
		this.failureMessage = (failure != null) ? failure.getMessage() : null;
	}

	public long getSequence() {
		return this.sequence;
	}

	public Instant getTimestamp() {
		return this.timestamp;
	}

	public Status getStatus() {
		return this.status;
	}

	public EasyRedisRegistryConfig getPrevious() {
		return this.previous;
	}

	public EasyRedisRegistryConfig getCurrent() {
		return this.current;
	}

	public Set<String> getChangedKeys() {
		return this.changedKeys;
	}

	public String getFailureType() {
		return this.failureType;
	}

	public String getFailureMessage() {
		return this.failureMessage;
	}

}

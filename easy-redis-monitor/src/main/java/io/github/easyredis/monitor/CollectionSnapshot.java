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

import java.time.Instant;

final class CollectionSnapshot<T> {

	enum Status {

		EMPTY, UP, STALE

	}

	private final Status status;

	private final T lastValue;

	private final Instant lastSuccess;

	private final Instant lastAttempt;

	private final String errorType;

	CollectionSnapshot(Status status, T lastValue, Instant lastSuccess, Instant lastAttempt, String errorType) {
		this.status = status;
		this.lastValue = lastValue;
		this.lastSuccess = lastSuccess;
		this.lastAttempt = lastAttempt;
		this.errorType = errorType;
	}

	static <T> CollectionSnapshot<T> empty() {
		return new CollectionSnapshot<>(Status.EMPTY, null, null, null, null);
	}

	Status getStatus() {
		return this.status;
	}

	T getLastValue() {
		return this.lastValue;
	}

	Instant getLastSuccess() {
		return this.lastSuccess;
	}

	Instant getLastAttempt() {
		return this.lastAttempt;
	}

	String getErrorType() {
		return this.errorType;
	}

}

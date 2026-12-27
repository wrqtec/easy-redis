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
package io.github.easyredis.idempotency;

/** Result of attempting to claim a request. */
public final class IdempotencyClaim {

	private final boolean acquired;

	private final IdempotencyRecord record;

	public IdempotencyClaim(boolean acquired, IdempotencyRecord record) {
		this.acquired = acquired;
		this.record = record;
	}

	/**
	 * @return true only for the caller that created the processing placeholder
	 */
	public boolean isAcquired() {
		return this.acquired;
	}

	/**
	 * @return the current state; never execute business logic for an unacquired claim
	 */
	public IdempotencyRecord getRecord() {
		return this.record;
	}

}

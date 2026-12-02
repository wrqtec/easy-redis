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

import java.util.Optional;

/** Business execution outcome together with the current idempotency state. */
public final class IdempotencyExecution<T> {

	private final boolean executed;

	private final T businessResult;

	private final IdempotencyRecord record;

	private IdempotencyExecution(boolean executed, T businessResult, IdempotencyRecord record) {
		this.executed = executed;
		this.businessResult = businessResult;
		this.record = record;
	}

	static <T> IdempotencyExecution<T> executed(T result, IdempotencyRecord record) {
		return new IdempotencyExecution<>(true, result, record);
	}

	static <T> IdempotencyExecution<T> notExecuted(IdempotencyRecord record) {
		return new IdempotencyExecution<>(false, null, record);
	}

	/**
	 * @return whether this caller entered the business operation
	 */
	public boolean isExecuted() {
		return this.executed;
	}

	/**
	 * @return business result only when this caller executed it; result replay is ER-302
	 */
	public Optional<T> getBusinessResult() {
		return Optional.ofNullable(this.businessResult);
	}

	/**
	 * @return current idempotency record
	 */
	public IdempotencyRecord getRecord() {
		return this.record;
	}

}

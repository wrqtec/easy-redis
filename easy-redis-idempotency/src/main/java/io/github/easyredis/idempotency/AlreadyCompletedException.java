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

/** The business operation already completed but no replayable result is available. */
public class AlreadyCompletedException extends EasyRedisIdempotencyException {

	private static final long serialVersionUID = 1L;

	private final IdempotencyRecord record;

	public AlreadyCompletedException(String message) {
		this(message, null);
	}

	public AlreadyCompletedException(String message, IdempotencyRecord record) {
		super(IdempotencyErrorCode.ALREADY_COMPLETED, message);
		this.record = record;
	}

	public Optional<IdempotencyRecord> getRecord() {
		return Optional.ofNullable(this.record);
	}

}

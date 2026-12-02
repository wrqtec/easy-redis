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

/** The business commit succeeded, but its idempotency success transition is unknown. */
public class IdempotencyUnknownException extends EasyRedisIdempotencyException {

	private static final long serialVersionUID = 1L;

	private final String key;

	private final String ownerToken;

	private final long generation;

	public IdempotencyUnknownException(IdempotencyRequest request, String message, Throwable cause) {
		super(IdempotencyErrorCode.COMMIT_UNKNOWN, message, cause);
		this.key = request.getKey();
		this.ownerToken = request.getOwnerToken();
		this.generation = request.getGeneration();
	}

	public IdempotencyUnknownException(IdempotencyRequest request, String message) {
		this(request, message, null);
	}

	public IdempotencyUnknownException(IdempotencyRecord record, String message) {
		super(IdempotencyErrorCode.COMMIT_UNKNOWN, message);
		this.key = record.getKey();
		this.ownerToken = record.getOwnerToken();
		this.generation = record.getGeneration();
	}

	/**
	 * @return logical idempotency key, never the result payload
	 */
	public String getKey() {
		return this.key;
	}

	public String getOwnerToken() {
		return this.ownerToken;
	}

	public long getGeneration() {
		return this.generation;
	}

}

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

import java.time.Instant;
import java.util.Optional;

/** Immutable snapshot of a persistent idempotency record. */
public final class IdempotencyRecord {

	private final String key;

	private final IdempotencyState state;

	private final String ownerToken;

	private final long generation;

	private final IdempotencyFingerprint fingerprint;

	private final Instant processingUntil;

	private final Instant updatedAt;

	public IdempotencyRecord(String key, IdempotencyState state, String ownerToken, long generation,
			IdempotencyFingerprint fingerprint, Instant processingUntil, Instant updatedAt) {
		this.key = key;
		this.state = state;
		this.ownerToken = ownerToken;
		this.generation = generation;
		this.fingerprint = fingerprint;
		this.processingUntil = processingUntil;
		this.updatedAt = updatedAt;
	}

	public String getKey() {
		return this.key;
	}

	public IdempotencyState getState() {
		return this.state;
	}

	public String getOwnerToken() {
		return this.ownerToken;
	}

	public long getGeneration() {
		return this.generation;
	}

	public IdempotencyFingerprint getFingerprint() {
		return this.fingerprint;
	}

	public Optional<Instant> getProcessingUntil() {
		return Optional.ofNullable(this.processingUntil);
	}

	public Instant getUpdatedAt() {
		return this.updatedAt;
	}

}

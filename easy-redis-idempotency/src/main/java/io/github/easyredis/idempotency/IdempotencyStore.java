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

/**
 * Atomic idempotency record storage. No API in this interface executes business logic.
 */
public interface IdempotencyStore extends AutoCloseable {

	/**
	 * Atomically create or inspect a processing placeholder.
	 * @return an acquired claim only for a new placeholder; all other states are
	 * non-acquired
	 * @throws IdempotencyConflictException when the key has another request fingerprint
	 */
	IdempotencyClaim acquire(IdempotencyRequest request);

	/**
	 * CAS a processing record to success using owner, generation and fingerprint.
	 * @throws IdempotencyCompletionException when the record is missing or no longer
	 * matches
	 */
	IdempotencyRecord complete(IdempotencyCompletion completion);

	/**
	 * Inspect a record and lazily apply lease/result expiry without admitting execution.
	 */
	Optional<IdempotencyRecord> find(String key);

	/**
	 * Atomically read the current result, lazily degrading an expired result to
	 * SUCCESS_WITHOUT_RESULT. Empty means there is no replayable payload.
	 */
	Optional<IdempotencyResult> findResult(String key);

	/**
	 * Delete a matching PROCESSING record and its result after a rollback. Terminal or
	 * mismatched records are never deleted.
	 * @return true only when this request's processing record was deleted
	 */
	boolean release(IdempotencyRequest request);

	/**
	 * Reconcile an externally verified committed business transaction. Only the exact
	 * EXPIRED_UNKNOWN record can become SUCCESS_WITHOUT_RESULT.
	 * @return true only when the expected UNKNOWN record was transitioned
	 */
	boolean reconcileSuccess(IdempotencyRecord expected);

	/**
	 * Discard an externally verified uncommitted UNKNOWN record so a new request may be
	 * admitted. Other states and stale records are never deleted.
	 * @return true only when the expected UNKNOWN record was deleted
	 */
	boolean discardUnknown(IdempotencyRecord expected);

	/**
	 * @return the Easy Redis instance name
	 */
	String getInstanceName();

	@Override
	void close();

}

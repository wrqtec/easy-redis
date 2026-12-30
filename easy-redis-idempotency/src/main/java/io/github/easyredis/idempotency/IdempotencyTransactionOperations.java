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

/** Adapter for a real business transaction manager. */
public interface IdempotencyTransactionOperations {

	/**
	 * Execute a callback in one business transaction. AfterCommit callback failures must
	 * remain visible to the caller; silently swallowing them would hide an unknown
	 * outcome.
	 * @param callback business callback
	 * @param <T> result type
	 * @return callback result after the transaction and its afterCommit hooks complete
	 * @throws Exception business, transaction or afterCommit failure
	 */
	<T> T execute(IdempotencyTransactionCallback<T> callback) throws Exception;

	/**
	 * Return whether {@link #execute(IdempotencyTransactionCallback) execute} returned
	 * normally while its afterCommit callbacks remain registered on an active outer
	 * transaction. This is queried only when no completion callback ran. The default is
	 * deliberately fail-closed for existing custom adapters.
	 * @return true only for a real pending outer transaction
	 */
	default boolean isAfterCommitPending() {
		return false;
	}

}

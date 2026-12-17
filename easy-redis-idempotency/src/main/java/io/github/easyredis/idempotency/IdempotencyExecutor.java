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

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Coordinates placeholder acquisition, business transactions and afterCommit completion.
 */
public final class IdempotencyExecutor {

	private final IdempotencyStore store;

	public IdempotencyExecutor(IdempotencyStore store) {
		this.store = Objects.requireNonNull(store, "store must not be null");
	}

	/**
	 * Execute business work at most once for an acquired placeholder. SUCCESS is written
	 * only by afterCommit. A rollback leaves PROCESSING to expire as EXPIRED_UNKNOWN. A
	 * failure after the business commit is surfaced as
	 * {@link IdempotencyUnknownException} and is never automatically replayed.
	 * @param request processing request
	 * @param transactions real or direct transaction operations
	 * @param business business operation
	 * @param <T> business result type
	 * @return execution outcome, or a non-executed current state
	 * @throws Exception business or transaction failure
	 */
	public <T> IdempotencyExecution<T> execute(IdempotencyRequest request,
			IdempotencyTransactionOperations transactions, IdempotencyBusinessOperation<T> business) throws Exception {
		return execute(request, transactions, business,
				(ignoredRequest, ignoredResult) -> IdempotencyCompletion.withoutResult(request));
	}

	/**
	 * Execute with a result-aware completion factory. Serialization and storage both run
	 * inside afterCommit and failures are reported as
	 * {@link IdempotencyUnknownException}.
	 */
	public <T> IdempotencyExecution<T> execute(IdempotencyRequest request,
			IdempotencyTransactionOperations transactions, IdempotencyBusinessOperation<T> business,
			IdempotencyCompletionFactory<T> completionFactory) throws Exception {
		Objects.requireNonNull(request, "request must not be null");
		Objects.requireNonNull(transactions, "transactions must not be null");
		Objects.requireNonNull(business, "business must not be null");
		Objects.requireNonNull(completionFactory, "completionFactory must not be null");
		IdempotencyClaim claim = this.store.acquire(request);
		if (!claim.isAcquired()) {
			return IdempotencyExecution.notExecuted(claim.getRecord());
		}
		AtomicReference<IdempotencyRecord> completed = new AtomicReference<>();
		AtomicReference<Object> businessResult = new AtomicReference<>();
		AtomicBoolean callbackInvoked = new AtomicBoolean();
		AtomicBoolean afterCommitRegistered = new AtomicBoolean();
		T result = transactions.execute(context -> {
			callbackInvoked.set(true);
			context.afterCommit(() -> completeAfterCommit(request, businessResult.get(), completed, completionFactory));
			afterCommitRegistered.set(true);
			T value = business.execute();
			businessResult.set(value);
			return value;
		});
		IdempotencyRecord record = completed.get();
		if (record != null) {
			return IdempotencyExecution.executed(result, record);
		}
		if (callbackInvoked.get() && afterCommitRegistered.get() && transactions.isAfterCommitPending()) {
			return IdempotencyExecution.executed(result, claim.getRecord());
		}
		throw new IdempotencyUnknownException(request,
				"transaction returned without confirming the idempotency afterCommit callback");
	}

	private <T> void completeAfterCommit(IdempotencyRequest request, Object businessResult,
			AtomicReference<IdempotencyRecord> completed, IdempotencyCompletionFactory<T> completionFactory) {
		try {
			@SuppressWarnings("unchecked")
			T result = (T) businessResult;
			completed.set(this.store.complete(completionFactory.create(request, result)));
		}
		catch (RuntimeException ex) {
			throw new IdempotencyUnknownException(request,
					"business transaction committed but the idempotency success transition is unknown; reconcile before retrying",
					ex);
		}
	}

}

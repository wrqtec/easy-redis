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
package io.github.easyredis.autoconfigure.boot2;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.easyredis.idempotency.IdempotencyTransactionCallback;
import io.github.easyredis.idempotency.IdempotencyTransactionOperations;

/** Spring transaction adapter with real afterCommit/rollback synchronization. */
public final class SpringIdempotencyTransactionOperations implements IdempotencyTransactionOperations {

	private final TransactionOperations transactions;

	private final Runnable rollbackAction;

	public SpringIdempotencyTransactionOperations(TransactionOperations transactions) {
		this(transactions, () -> {
		});
	}

	public SpringIdempotencyTransactionOperations(TransactionOperations transactions, Runnable rollbackAction) {
		this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
		this.rollbackAction = Objects.requireNonNull(rollbackAction, "rollbackAction must not be null");
	}

	public SpringIdempotencyTransactionOperations(PlatformTransactionManager transactionManager) {
		this(transactionManager, () -> {
		});
	}

	public SpringIdempotencyTransactionOperations(PlatformTransactionManager transactionManager,
			Runnable rollbackAction) {
		this(new TransactionTemplate(transactionManager), rollbackAction);
	}

	@Override
	public <T> T execute(IdempotencyTransactionCallback<T> callback) throws Exception {
		Objects.requireNonNull(callback, "callback must not be null");
		try {
			return this.transactions.execute(status -> {
				List<Runnable> afterCommit = new ArrayList<>();
				TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
					@Override
					public void afterCommit() {
						for (Runnable runnable : afterCommit) {
							runnable.run();
						}
					}

					@Override
					public void afterCompletion(int status) {
						if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
							SpringIdempotencyTransactionOperations.this.rollbackAction.run();
						}
					}
				});
				try {
					return callback.doInTransaction(afterCommit::add);
				}
				catch (RuntimeException | Error ex) {
					throw ex;
				}
				catch (Exception ex) {
					throw new CheckedCallbackException(ex);
				}
			});
		}
		catch (CheckedCallbackException ex) {
			throw ex.failure;
		}
	}

	private static final class CheckedCallbackException extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final Exception failure;

		private CheckedCallbackException(Exception failure) {
			super(failure);
			this.failure = failure;
		}

	}

	@Override
	public boolean isAfterCommitPending() {
		return TransactionSynchronizationManager.isActualTransactionActive()
				&& TransactionSynchronizationManager.isSynchronizationActive();
	}

}

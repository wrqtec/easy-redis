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

import java.util.ArrayList;
import java.util.List;

/** Transaction adapters supplied by the component itself. */
public final class IdempotencyTransactions {

	private IdempotencyTransactions() {
	}

	/**
	 * Execute without a business transaction manager. The afterCommit hook runs only when
	 * business logic returns normally. This provides at-most-once semantics but no
	 * atomicity with an external database; use a Spring adapter for real transactional
	 * boundaries.
	 * @return direct transaction operations
	 */
	public static IdempotencyTransactionOperations direct() {
		return new IdempotencyTransactionOperations() {
			@Override
			public <T> T execute(IdempotencyTransactionCallback<T> callback) throws Exception {
				List<Runnable> afterCommit = new ArrayList<>();
				T result = callback.doInTransaction(afterCommit::add);
				for (Runnable callbackAfterCommit : afterCommit) {
					callbackAfterCommit.run();
				}
				return result;
			}
		};
	}

}

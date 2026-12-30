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
package io.github.easyredis.core.ops;

/**
 * Callback that fills one {@code MULTI}/{@code EXEC} transaction. Invoked synchronously
 * by {@link EasyRedisClient#transaction(TransactionCallback) transaction} with a
 * constrained command view; when the callback returns, {@code EXEC} runs and the
 * dedicated connection is guaranteed to be returned to the pool. If the callback throws,
 * the transaction is discarded — every queued command resolves
 * {@link PipelineOutcome#NOT_SENT NOT_SENT}, provably never executed — and the exception
 * propagates.
 *
 * @since 1.0.0
 */
@FunctionalInterface
public interface TransactionCallback {

	/**
	 * Queue the commands of the transaction.
	 * @param commands the constrained transaction command view, valid only inside this
	 * callback
	 */
	void execute(TransactionCommands commands);

}

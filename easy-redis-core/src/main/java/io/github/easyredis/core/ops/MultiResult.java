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
 * Per-command outcomes of a {@code MULTI}/{@code EXEC} transaction (see
 * {@link EasyRedisClient#transaction(TransactionCallback) transaction}). Redis
 * transactions do not roll back: individual commands may fail while the rest of the batch
 * executes, which is why every command carries its own outcome.
 * {@link PipelineOutcome#NOT_SENT NOT_SENT} marks commands that provably never ran
 * (discarded transaction) and are safe to replay; {@link PipelineOutcome#UNKNOWN UNKNOWN}
 * marks commands whose server-side fate could not be determined — never blindly replay
 * those.
 *
 * @since 1.0.0
 */
public interface MultiResult {

	/**
	 * Number of queued commands.
	 * @return the command count
	 */
	int size();

	/**
	 * Outcome of one command.
	 * @param handle the enqueue handle
	 * @return the outcome
	 */
	PipelineOutcome outcome(MultiHandle handle);

	/**
	 * Decoded value of a {@link PipelineOutcome#SUCCESS SUCCESS} command. Reading the
	 * value of a non-successful command fails fast instead of returning a misleading
	 * {@code null}.
	 * @param <T> the value type
	 * @param handle the enqueue handle
	 * @param type the expected type
	 * @return the value
	 */
	<T> T value(MultiHandle handle, Class<T> type);

	/**
	 * The failure of a {@link PipelineOutcome#FAILED FAILED} command, {@code null}
	 * otherwise.
	 * @param handle the enqueue handle
	 * @return the failure or {@code null}
	 */
	Throwable error(MultiHandle handle);

	/**
	 * Number of {@link PipelineOutcome#SUCCESS SUCCESS} commands.
	 * @return the success count
	 */
	int successCount();

	/**
	 * Whether every command has a definitive outcome (no {@code NOT_SENT} and no
	 * {@code UNKNOWN}); only then was the connection returned to the pool.
	 * @return {@code true} when fully resolved
	 */
	boolean isFullyResolved();

}

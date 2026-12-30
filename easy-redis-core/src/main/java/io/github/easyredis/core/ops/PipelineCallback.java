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
 * Callback that fills one pipeline batch. Invoked synchronously by
 * {@link EasyRedisClient#pipeline(PipelineCallback) pipeline} with a constrained command
 * view; when the callback returns, the batch is flushed and the borrowed connection is
 * guaranteed to be returned to the pool (design §8.2). If the callback throws, the batch
 * is closed without flushing — every buffered command resolves
 * {@link PipelineOutcome#NOT_SENT NOT_SENT} — and the exception propagates.
 *
 * @author Easy Redis contributors
 */
@FunctionalInterface
public interface PipelineCallback {

	/**
	 * Enqueue the commands of the batch.
	 * @param commands the constrained pipeline command view, valid only inside this
	 * callback
	 */
	void execute(PipelineCommands commands);

}

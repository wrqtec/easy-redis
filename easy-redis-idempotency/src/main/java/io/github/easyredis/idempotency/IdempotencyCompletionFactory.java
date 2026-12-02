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

/** Creates the success completion inside the transaction afterCommit callback. */
@FunctionalInterface
public interface IdempotencyCompletionFactory<T> {

	/**
	 * Create a completion from the committed business result.
	 * @param request original processing request
	 * @param result business return value, possibly null for void methods
	 * @return a valid completion
	 */
	IdempotencyCompletion create(IdempotencyRequest request, T result);

}

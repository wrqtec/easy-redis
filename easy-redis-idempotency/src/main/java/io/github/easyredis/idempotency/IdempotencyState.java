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

/** Persistent state of one idempotency record. */
public enum IdempotencyState {

	/** The owner may still be executing; no second invocation is admitted. */
	PROCESSING,

	/** The first invocation committed and its result is still available. */
	SUCCESS_WITH_RESULT,

	/** The first invocation committed, but no replayable result is retained. */
	SUCCESS_WITHOUT_RESULT,

	/** The processing lease expired before a terminal result was recorded. */
	EXPIRED_UNKNOWN

}

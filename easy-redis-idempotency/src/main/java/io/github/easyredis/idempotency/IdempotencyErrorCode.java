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

/** Stable {@code ER-IDEM-xxx} component error codes. */
public enum IdempotencyErrorCode {

	/** Invalid request, fingerprint, token, duration or script reply. */
	IDEMPOTENCY_USAGE("ER-IDEM-001"),

	/** The same idempotency key was reused with another request fingerprint. */
	FINGERPRINT_CONFLICT("ER-IDEM-002"),

	/** The store no longer accepts operations. */
	STORE_CLOSED("ER-IDEM-003"),

	/** A named script returned an empty, malformed or unexpected reply. */
	STATE_SCRIPT("ER-IDEM-004"),

	/** Completion does not match the current owner, generation or processing state. */
	COMPLETION_CONFLICT("ER-IDEM-005"),

	/** The business transaction committed but the success transition is not confirmed. */
	COMMIT_UNKNOWN("ER-IDEM-006"),

	/** A matching request is still being processed. */
	PROCESSING("ER-IDEM-007"),

	/** The operation completed but no result can be replayed. */
	ALREADY_COMPLETED("ER-IDEM-008"),

	/** A stored result or serializer does not match the replay contract. */
	RESULT_INVALID("ER-IDEM-009");

	private final String code;

	IdempotencyErrorCode(String code) {
		this.code = code;
	}

	/**
	 * @return the stable error code
	 */
	public String getCode() {
		return this.code;
	}

}

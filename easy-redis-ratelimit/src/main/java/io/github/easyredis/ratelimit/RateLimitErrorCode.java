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
package io.github.easyredis.ratelimit;

/** Stable {@code ER-RATE-xxx} component error codes. */
public enum RateLimitErrorCode {

	/** The configured limit definitively rejected the request. */
	RATE_LIMITED("ER-RATE-001"),

	/** Invalid rule, annotation, duration, or arithmetic bounds. */
	RATE_LIMIT_USAGE("ER-RATE-002"),

	/** The manager or its work scope no longer accepts acquisitions. */
	RATE_LIMIT_MANAGER_CLOSED("ER-RATE-003"),

	/** A named script returned an empty, malformed, or failed reply. */
	RATE_LIMIT_SCRIPT("ER-RATE-004"),

	/** The exact sliding-window log exceeded its configured entry budget. */
	WINDOW_BUDGET_EXCEEDED("ER-RATE-005");

	private final String code;

	RateLimitErrorCode(String code) {
		this.code = code;
	}

	/**
	 * @return the stable error code
	 */
	public String getCode() {
		return this.code;
	}

}

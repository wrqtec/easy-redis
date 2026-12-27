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

import java.time.Duration;
import java.util.UUID;

/** Immutable request to claim an idempotency record. */
public final class IdempotencyRequest {

	private final String key;

	private final String ownerToken;

	private final long generation;

	private final IdempotencyFingerprint fingerprint;

	private final Duration processingTimeout;

	private final Duration recordRetention;

	private IdempotencyRequest(Builder builder) {
		this.key = requireText(builder.key, "key");
		this.ownerToken = requireToken(builder.ownerToken);
		if (builder.generation <= 0) {
			throw new IdempotencyUsageException("generation must be positive");
		}
		this.generation = builder.generation;
		if (builder.fingerprint == null) {
			throw new IdempotencyUsageException("fingerprint must not be null");
		}
		this.fingerprint = builder.fingerprint;
		this.processingTimeout = positive(builder.processingTimeout, "processingTimeout");
		this.recordRetention = positive(builder.recordRetention, "recordRetention");
		if (millis(this.recordRetention, "recordRetention") < millis(this.processingTimeout, "processingTimeout")) {
			throw new IdempotencyUsageException("recordRetention must be at least processingTimeout");
		}
	}

	/** Start a request with an explicit owner and generation. */
	public static Builder builder(String key, IdempotencyFingerprint fingerprint) {
		return new Builder(key, fingerprint);
	}

	/** Start the first generation with a cryptographically random owner token. */
	public static IdempotencyRequest newRequest(String key, IdempotencyFingerprint fingerprint,
			Duration processingTimeout, Duration recordRetention) {
		return builder(key, fingerprint).ownerToken(UUID.randomUUID().toString())
			.generation(1)
			.processingTimeout(processingTimeout)
			.recordRetention(recordRetention)
			.build();
	}

	public String getKey() {
		return this.key;
	}

	public String getOwnerToken() {
		return this.ownerToken;
	}

	public long getGeneration() {
		return this.generation;
	}

	public IdempotencyFingerprint getFingerprint() {
		return this.fingerprint;
	}

	public Duration getProcessingTimeout() {
		return this.processingTimeout;
	}

	public Duration getRecordRetention() {
		return this.recordRetention;
	}

	long processingTimeoutMillis() {
		return millis(this.processingTimeout, "processingTimeout");
	}

	long recordRetentionMillis() {
		return millis(this.recordRetention, "recordRetention");
	}

	private static Duration positive(Duration value, String name) {
		if (value == null || value.isZero() || value.isNegative()) {
			throw new IdempotencyUsageException(name + " must be positive");
		}
		millis(value, name);
		return value;
	}

	private static long millis(Duration value, String name) {
		try {
			long millis = value.toMillis();
			if (millis <= 0) {
				throw new IdempotencyUsageException(name + " must be at least one millisecond");
			}
			return millis;
		}
		catch (ArithmeticException ex) {
			throw new IdempotencyUsageException(name + " exceeds millisecond arithmetic bounds", ex);
		}
	}

	private static String requireText(String value, String name) {
		if (value == null || value.trim().isEmpty()) {
			throw new IdempotencyUsageException(name + " must not be blank");
		}
		return value;
	}

	private static String requireToken(String value) {
		requireText(value, "ownerToken");
		if (value.length() > 256) {
			throw new IdempotencyUsageException("ownerToken must not exceed 256 characters");
		}
		for (int index = 0; index < value.length(); index++) {
			if (Character.isWhitespace(value.charAt(index))) {
				throw new IdempotencyUsageException("ownerToken must not contain whitespace");
			}
		}
		return value;
	}

	/** Builder for an idempotency claim. */
	public static final class Builder {

		private final String key;

		private final IdempotencyFingerprint fingerprint;

		private String ownerToken;

		private long generation = 1;

		private Duration processingTimeout;

		private Duration recordRetention;

		private Builder(String key, IdempotencyFingerprint fingerprint) {
			this.key = key;
			this.fingerprint = fingerprint;
		}

		public Builder ownerToken(String value) {
			this.ownerToken = value;
			return this;
		}

		public Builder generation(long value) {
			this.generation = value;
			return this;
		}

		public Builder processingTimeout(Duration value) {
			this.processingTimeout = value;
			return this;
		}

		public Builder recordRetention(Duration value) {
			this.recordRetention = value;
			return this;
		}

		public IdempotencyRequest build() {
			return new IdempotencyRequest(this);
		}

	}

}

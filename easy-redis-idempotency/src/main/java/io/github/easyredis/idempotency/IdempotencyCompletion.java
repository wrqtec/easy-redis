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
import java.util.Arrays;
import java.util.Optional;

/** Terminal success to be CAS-applied to an existing processing record. */
public final class IdempotencyCompletion {

	private final IdempotencyRequest request;

	private final byte[] result;

	private final String serializerId;

	private final Duration resultTtl;

	private IdempotencyCompletion(IdempotencyRequest request, byte[] result, String serializerId, Duration resultTtl) {
		if (request == null) {
			throw new IdempotencyUsageException("request must not be null");
		}
		this.request = request;
		this.result = result == null ? null : result.clone();
		this.serializerId = serializerId;
		this.resultTtl = resultTtl;
	}

	/** Complete without retaining a replayable result. */
	public static IdempotencyCompletion withoutResult(IdempotencyRequest request) {
		return new IdempotencyCompletion(request, null, null, null);
	}

	/** Complete with an independently expiring result envelope. */
	public static IdempotencyCompletion withResult(IdempotencyRequest request, byte[] result, String serializerId,
			Duration resultTtl) {
		if (result == null) {
			throw new IdempotencyUsageException("result must not be null; use withoutResult for no cached result");
		}
		if (serializerId == null || serializerId.trim().isEmpty() || serializerId.length() > 128) {
			throw new IdempotencyUsageException("serializerId must be non-blank and at most 128 characters");
		}
		for (int index = 0; index < serializerId.length(); index++) {
			if (Character.isWhitespace(serializerId.charAt(index))) {
				throw new IdempotencyUsageException("serializerId must not contain whitespace");
			}
		}
		if (resultTtl == null || resultTtl.isZero() || resultTtl.isNegative()) {
			throw new IdempotencyUsageException("resultTtl must be positive when result caching is enabled");
		}
		try {
			if (resultTtl.toMillis() <= 0) {
				throw new IdempotencyUsageException("resultTtl must be at least one millisecond");
			}
		}
		catch (ArithmeticException ex) {
			throw new IdempotencyUsageException("resultTtl exceeds millisecond arithmetic bounds", ex);
		}
		return new IdempotencyCompletion(request, result, serializerId, resultTtl);
	}

	public IdempotencyRequest getRequest() {
		return this.request;
	}

	public Optional<byte[]> getResult() {
		return this.result == null ? Optional.empty() : Optional.of(this.result.clone());
	}

	public Optional<String> getSerializerId() {
		return Optional.ofNullable(this.serializerId);
	}

	public Optional<Duration> getResultTtl() {
		return Optional.ofNullable(this.resultTtl);
	}

	public boolean hasResult() {
		return this.result != null;
	}

	byte[] resultBytes() {
		return this.result == null ? null : Arrays.copyOf(this.result, this.result.length);
	}

	long resultTtlMillis() {
		return this.resultTtl.toMillis();
	}

}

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

/** Stored result payload and its stable serializer identifier. */
public final class IdempotencyResult {

	private final String serializerId;

	private final byte[] payload;

	public IdempotencyResult(String serializerId, byte[] payload) {
		if (serializerId == null || serializerId.trim().isEmpty() || containsWhitespace(serializerId)) {
			throw new IdempotencyUsageException("result serializerId must be non-blank and contain no whitespace");
		}
		if (payload == null || payload.length == 0) {
			throw new IdempotencyUsageException("result payload must not be empty");
		}
		this.serializerId = serializerId;
		this.payload = payload.clone();
	}

	private static boolean containsWhitespace(String value) {
		for (int index = 0; index < value.length(); index++) {
			if (Character.isWhitespace(value.charAt(index))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * @return the stable serializer identifier
	 */
	public String getSerializerId() {
		return this.serializerId;
	}

	/**
	 * @return a defensive copy of the serialized payload
	 */
	public byte[] getPayload() {
		return this.payload.clone();
	}

	byte[] payload() {
		return this.payload.clone();
	}

}

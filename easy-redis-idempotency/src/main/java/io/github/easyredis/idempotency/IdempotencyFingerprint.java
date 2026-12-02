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

import java.util.Objects;
import java.util.regex.Pattern;

/** A SHA-256 request fingerprint represented by 64 lowercase hexadecimal characters. */
public final class IdempotencyFingerprint {

	private static final Pattern HEX_SHA_256 = Pattern.compile("[0-9a-f]{64}");

	private final String value;

	private IdempotencyFingerprint(String value) {
		this.value = value;
	}

	/**
	 * Validate and wrap a fingerprint.
	 * @param value 64 lowercase hexadecimal characters
	 * @return the fingerprint
	 */
	public static IdempotencyFingerprint of(String value) {
		if (value == null || !HEX_SHA_256.matcher(value).matches()) {
			throw new IdempotencyUsageException("fingerprint must contain 64 lowercase hexadecimal characters");
		}
		return new IdempotencyFingerprint(value);
	}

	/**
	 * @return the encoded fingerprint
	 */
	public String getValue() {
		return this.value;
	}

	@Override
	public boolean equals(Object other) {
		return this == other || (other instanceof IdempotencyFingerprint
				&& this.value.equals(((IdempotencyFingerprint) other).value));
	}

	@Override
	public int hashCode() {
		return Objects.hash(this.value);
	}

	@Override
	public String toString() {
		return this.value;
	}

}

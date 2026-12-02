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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacSha256RequestFingerprintTests {

	private static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

	@Test
	void fingerprintIsDeterministicAndDomainSeparated() {
		HmacSha256RequestFingerprint factory = new HmacSha256RequestFingerprint(SECRET);
		IdempotencyFingerprint first = factory.fingerprint("submit", "order:1", "tenant-a", "user-a",
				bytes("amount=10"));
		assertThat(factory.fingerprint("submit", "order:1", "tenant-a", "user-a", bytes("amount=10"))).isEqualTo(first);
		assertThat(first.getValue()).matches("[0-9a-f]{64}");
		assertThat(factory.fingerprint("submit", "order:1", "tenant-b", "user-a", bytes("amount=10")))
			.isNotEqualTo(first);
		assertThat(factory.fingerprint("submit", "order:1", "tenant-a", null, bytes("amount=10"))).isNotEqualTo(first);
		assertThat(factory.fingerprint("submit", "order:1", "tenant-a", "user-a", bytes("amount=11")))
			.isNotEqualTo(first);
	}

	@Test
	void lengthPrefixPreventsDelimiterAndNullCollisions() {
		HmacSha256RequestFingerprint factory = new HmacSha256RequestFingerprint(SECRET);
		assertThat(factory.fingerprint("a|b", "c", null, null, bytes("payload")))
			.isNotEqualTo(factory.fingerprint("a", "b|c", null, null, bytes("payload")));
		assertThat(factory.fingerprint("op", "key", null, null, bytes("payload")))
			.isNotEqualTo(factory.fingerprint("op", "key", "", null, bytes("payload")));
	}

	@Test
	void secretIsDefensivelyCopied() {
		byte[] secret = Arrays.copyOf(SECRET, SECRET.length);
		HmacSha256RequestFingerprint factory = new HmacSha256RequestFingerprint(secret);
		IdempotencyFingerprint expected = factory.fingerprint("op", "key", null, null, bytes("payload"));
		Arrays.fill(secret, (byte) 0);
		assertThat(factory.fingerprint("op", "key", null, null, bytes("payload"))).isEqualTo(expected);
	}

	@Test
	void invalidInputsFailFast() {
		assertThatThrownBy(() -> new HmacSha256RequestFingerprint(new byte[31]))
			.isInstanceOf(IdempotencyUsageException.class);
		HmacSha256RequestFingerprint factory = new HmacSha256RequestFingerprint(SECRET);
		assertThatThrownBy(() -> factory.fingerprint(" ", "key", null, null, new byte[0]))
			.isInstanceOf(IdempotencyUsageException.class);
		assertThatThrownBy(() -> factory.fingerprint("op", "key", null, null, null))
			.isInstanceOf(IdempotencyUsageException.class);
		assertThatThrownBy(() -> IdempotencyFingerprint.of("not-a-fingerprint"))
			.isInstanceOf(IdempotencyUsageException.class);
	}

	private static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

}

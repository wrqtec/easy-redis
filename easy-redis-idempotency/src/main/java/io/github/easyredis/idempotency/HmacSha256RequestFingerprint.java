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

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC-SHA-256 over length-prefixed request components. The caller supplies a canonical
 * payload; this class never logs or retains that payload or the secret.
 */
public final class HmacSha256RequestFingerprint {

	private static final String ALGORITHM = "HmacSHA256";

	private final byte[] secret;

	/**
	 * @param secret at least 32 bytes; defensively copied
	 */
	public HmacSha256RequestFingerprint(byte[] secret) {
		if (secret == null || secret.length < 32) {
			throw new IdempotencyUsageException("HMAC secret must contain at least 32 bytes");
		}
		this.secret = secret.clone();
	}

	/**
	 * Fingerprint one canonical request. Null tenant/subject values have a distinct
	 * marker; component boundaries cannot be changed by delimiters in their values.
	 * @param operation stable business operation name
	 * @param key logical idempotency key
	 * @param tenant optional tenant identifier
	 * @param subject optional authenticated subject
	 * @param canonicalPayload canonical request parameters, without the operation/key
	 * @return the deterministic request fingerprint
	 */
	public IdempotencyFingerprint fingerprint(String operation, String key, String tenant, String subject,
			byte[] canonicalPayload) {
		if (operation == null || operation.trim().isEmpty() || key == null || key.trim().isEmpty()) {
			throw new IdempotencyUsageException("operation and key must not be blank");
		}
		if (canonicalPayload == null) {
			throw new IdempotencyUsageException("canonicalPayload must not be null");
		}
		try {
			Mac mac = Mac.getInstance(ALGORITHM);
			mac.init(new SecretKeySpec(this.secret, ALGORITHM));
			update(mac, operation.getBytes(StandardCharsets.UTF_8));
			update(mac, key.getBytes(StandardCharsets.UTF_8));
			update(mac, tenant == null ? null : tenant.getBytes(StandardCharsets.UTF_8));
			update(mac, subject == null ? null : subject.getBytes(StandardCharsets.UTF_8));
			update(mac, canonicalPayload);
			return IdempotencyFingerprint.of(hex(mac.doFinal()));
		}
		catch (GeneralSecurityException ex) {
			throw new EasyRedisIdempotencyException(IdempotencyErrorCode.IDEMPOTENCY_USAGE, "HmacSHA256 is unavailable",
					ex);
		}
	}

	private static void update(Mac mac, byte[] value) {
		mac.update(ByteBuffer.allocate(4).putInt(value == null ? -1 : value.length).array());
		if (value != null) {
			mac.update(value);
		}
	}

	private static String hex(byte[] value) {
		StringBuilder result = new StringBuilder(value.length * 2);
		for (byte item : value) {
			result.append(Character.forDigit((item >>> 4) & 0xf, 16));
			result.append(Character.forDigit(item & 0xf, 16));
		}
		return result.toString();
	}

	/** Best-effort secret cleanup when this factory is permanently discarded. */
	public void destroy() {
		Arrays.fill(this.secret, (byte) 0);
	}

}

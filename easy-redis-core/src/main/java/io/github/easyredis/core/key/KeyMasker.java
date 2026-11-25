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
package io.github.easyredis.core.key;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Masks keys before they reach logs, exceptions, metrics or listeners. The masked form
 * keeps a short, non-sensitive prefix plus a stable SHA-256 fingerprint so the same key
 * can be correlated across log lines without ever revealing the full key.
 *
 * <p>
 * Documented trade-off (design §12): the fingerprint is an unkeyed hash. It is a
 * correlation aid, not anonymization — low-entropy keys (e.g. sequential ids) can be
 * enumerated against it. Deployments that need keyed anonymization should supply an
 * HMAC-based masker through the same call sites; never log raw keys to compensate.
 *
 * @author Easy Redis contributors
 */
public final class KeyMasker {

	private static final int VISIBLE_PREFIX = 2;

	private static final int FINGERPRINT_HEX = 8;

	private KeyMasker() {
	}

	/**
	 * Return an opaque {@code label:xxxxxxxx} fingerprint of a sensitive value, for
	 * slow-command event details (e.g. {@code hash:a1b2c3d4} for a key or
	 * {@code script:9f8e7d6c} for a script name). Nothing of the original value is
	 * revealed; the fingerprint is deterministic so repeated occurrences correlate.
	 * @param label short classifier such as {@code hash} or {@code script}
	 * @param value sensitive value, must not be null
	 * @return opaque labeled fingerprint, safe for slow-command events
	 */
	public static String fingerprint(String label, String value) {
		if (value == null) {
			throw new IllegalArgumentException("value must not be null");
		}
		return label + ":" + fingerprint(value);
	}

	/**
	 * Mask a logical key. Very short keys are fully masked; longer keys keep their first
	 * two characters followed by {@code *} and an 8-hex-char fingerprint.
	 * @param key the raw key, must not be null
	 * @return the masked form, never containing the full key
	 */
	public static String mask(String key) {
		if (key == null) {
			throw new IllegalArgumentException("key must not be null");
		}
		String fingerprint = fingerprint(key);
		if (key.length() <= VISIBLE_PREFIX) {
			return "**" + fingerprint;
		}
		return key.substring(0, VISIBLE_PREFIX) + "*" + fingerprint;
	}

	private static String fingerprint(String key) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest(key.getBytes(StandardCharsets.UTF_8));
			StringBuilder hex = new StringBuilder(FINGERPRINT_HEX);
			for (int i = 0; i < FINGERPRINT_HEX / 2; i++) {
				hex.append(Character.forDigit((hash[i] >> 4) & 0xF, 16));
				hex.append(Character.forDigit(hash[i] & 0xF, 16));
			}
			return hex.toString();
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is required by the Java platform", ex);
		}
	}

}

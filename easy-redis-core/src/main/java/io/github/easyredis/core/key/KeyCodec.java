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

/**
 * The single place logical keys and pub/sub channels become physical bytes. Every key
 * entry point — data structure ops, batch, SCAN {@code MATCH}, Lua {@code KEYS},
 * transactions and internal component keys — goes through this codec, so the same logical
 * key always maps to the same physical key. Keys are UTF-8 strings; the prefix is
 * resolved per call through the {@link KeyPrefixStrategy}.
 *
 * <p>
 * Pub/Sub channels live in a different namespace than Redis keys and use the independent
 * {@code channelPrefix} so business key rules never leak into message topics.
 *
 * <p>
 * Instances are immutable and thread-safe.
 *
 * @author Easy Redis contributors
 */
public final class KeyCodec {

	private final KeyPrefixStrategy keyPrefixStrategy;

	private final String channelPrefix;

	private KeyCodec(KeyPrefixStrategy keyPrefixStrategy, String channelPrefix) {
		this.keyPrefixStrategy = keyPrefixStrategy;
		this.channelPrefix = channelPrefix;
	}

	/**
	 * Create a codec.
	 * @param keyPrefixStrategy resolves the key prefix per call, never {@code null}
	 * @param channelPrefix the fixed prefix for pub/sub channels, may be empty, never
	 * {@code null}
	 * @return a codec
	 */
	public static KeyCodec of(KeyPrefixStrategy keyPrefixStrategy, String channelPrefix) {
		if (keyPrefixStrategy == null) {
			throw new IllegalArgumentException("keyPrefixStrategy must not be null");
		}
		if (channelPrefix == null) {
			throw new IllegalArgumentException("channelPrefix must not be null");
		}
		return new KeyCodec(keyPrefixStrategy, channelPrefix);
	}

	/**
	 * Create a codec with fixed prefixes.
	 * @param keyPrefix the fixed key prefix, may be empty
	 * @param channelPrefix the fixed channel prefix, may be empty
	 * @return a codec
	 */
	public static KeyCodec of(String keyPrefix, String channelPrefix) {
		return of(KeyPrefixStrategy.fixed(keyPrefix), channelPrefix);
	}

	/**
	 * Encode a logical key into physical bytes.
	 * @param logicalKey the key as the application sees it, never {@code null} or empty
	 * @return the physical key bytes (prefix + logical key, UTF-8)
	 */
	public byte[] encode(String logicalKey) {
		requireValidKey(logicalKey);
		return encodeCurrentPrefix(this.keyPrefixStrategy.resolvePrefix(), logicalKey);
	}

	private static byte[] encodeCurrentPrefix(String prefix, String logicalKey) {
		int prefixLength = prefix.length();
		byte[] encoded = new byte[prefixLength + logicalKey.length()];
		int offset = 0;
		for (int index = 0; index < prefixLength; index++) {
			char value = prefix.charAt(index);
			if (value > 0x7f) {
				return (prefix + logicalKey).getBytes(StandardCharsets.UTF_8);
			}
			encoded[offset++] = (byte) value;
		}
		for (int index = 0; index < logicalKey.length(); index++) {
			char value = logicalKey.charAt(index);
			if (value > 0x7f) {
				return (prefix + logicalKey).getBytes(StandardCharsets.UTF_8);
			}
			encoded[offset++] = (byte) value;
		}
		return encoded;
	}

	/**
	 * Encode a logical glob pattern for SCAN {@code MATCH}. Glob meta characters inside
	 * the caller's pattern keep their meaning; the resolved prefix is escaped so a prefix
	 * containing glob characters can never widen or corrupt the match.
	 * @param logicalPattern the caller's pattern, never {@code null} or empty
	 * @return the physical pattern bytes
	 */
	public byte[] encodePattern(String logicalPattern) {
		requireValidKey(logicalPattern);
		return (escapeGlob(this.keyPrefixStrategy.resolvePrefix()) + logicalPattern).getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * Encode a logical pub/sub channel using the channel prefix — never the key prefix.
	 * @param logicalChannel the channel name, never {@code null} or empty
	 * @return the physical channel bytes
	 */
	public byte[] encodeChannel(String logicalChannel) {
		requireValidKey(logicalChannel);
		return (this.channelPrefix + logicalChannel).getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * Decode a physical key back to its logical form by stripping the current prefix.
	 * Used for SCAN results. If the physical key does not start with the current prefix
	 * it is returned unchanged — a prefix change never corrupts foreign keys.
	 *
	 * <p>
	 * Constraint: decoding resolves the prefix at decode time. With a dynamic
	 * tenant-scoped {@link KeyPrefixStrategy} the tenant context must be the same one
	 * that wrote the key — callers must propagate the writing context explicitly, never
	 * decode under a different tenant.
	 * @param physicalKey the raw key bytes from Redis, never {@code null}
	 * @return the logical key
	 */
	public String decode(byte[] physicalKey) {
		if (physicalKey == null) {
			throw new IllegalArgumentException("physicalKey must not be null");
		}
		String physical = new String(physicalKey, StandardCharsets.UTF_8);
		String prefix = this.keyPrefixStrategy.resolvePrefix();
		if (!prefix.isEmpty() && physical.startsWith(prefix)) {
			return physical.substring(prefix.length());
		}
		return physical;
	}

	/**
	 * Decode a physical channel back to its logical form by stripping the channel prefix.
	 * @param physicalChannel the raw channel bytes from Redis, never {@code null}
	 * @return the logical channel
	 */
	public String decodeChannel(byte[] physicalChannel) {
		if (physicalChannel == null) {
			throw new IllegalArgumentException("physicalChannel must not be null");
		}
		String physical = new String(physicalChannel, StandardCharsets.UTF_8);
		if (!this.channelPrefix.isEmpty() && physical.startsWith(this.channelPrefix)) {
			return physical.substring(this.channelPrefix.length());
		}
		return physical;
	}

	/**
	 * Escape Redis glob meta characters ({@code *}, {@code ?}, {@code [}, {@code ]},
	 * {@code \}) so the result matches literally.
	 * @param value the literal value
	 * @return the escaped value
	 */
	public static String escapeGlob(String value) {
		StringBuilder escaped = new StringBuilder(value.length());
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c == '*' || c == '?' || c == '[' || c == ']' || c == '\\') {
				escaped.append('\\');
			}
			escaped.append(c);
		}
		return escaped.toString();
	}

	private static void requireValidKey(String logicalKey) {
		if (logicalKey == null) {
			throw new IllegalArgumentException("key must not be null");
		}
		if (logicalKey.isEmpty()) {
			throw new IllegalArgumentException("key must not be empty");
		}
	}

}

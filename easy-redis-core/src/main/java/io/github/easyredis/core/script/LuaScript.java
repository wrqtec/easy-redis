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
package io.github.easyredis.core.script;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * A named, reviewed Lua script. Scripts are executed by SHA-1 digest ({@code EVALSHA});
 * the digest is computed exactly the way Redis does it, over the UTF-8 bytes of the
 * source, so a {@code SCRIPT LOAD} warm-up is only needed after a {@code NOSCRIPT} reply
 * on the current node.
 *
 * @since 1.0.0
 */
public final class LuaScript {

	private final String name;

	private final String source;

	private final String sha1;

	private LuaScript(String name, String source) {
		this.name = name;
		this.source = source;
		this.sha1 = sha1(source.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Create a script.
	 * @param name unique logical name within one registry, must be non-blank
	 * @param source the Lua source, must be non-blank
	 * @return the script
	 */
	public static LuaScript of(String name, String source) {
		if (name == null || name.trim().isEmpty()) {
			throw new IllegalArgumentException("script name must not be blank");
		}
		if (source == null || source.trim().isEmpty()) {
			throw new IllegalArgumentException("script source must not be blank");
		}
		return new LuaScript(name.trim(), source);
	}

	/**
	 * The logical name.
	 * @return the name
	 */
	public String getName() {
		return this.name;
	}

	/**
	 * The Lua source.
	 * @return the source
	 */
	public String getSource() {
		return this.source;
	}

	/**
	 * The lowercase hex SHA-1 digest used by {@code EVALSHA}.
	 * @return the digest
	 */
	public String getSha1() {
		return this.sha1;
	}

	private static String sha1(byte[] bytes) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-1");
			byte[] hash = digest.digest(bytes);
			StringBuilder out = new StringBuilder(hash.length * 2);
			for (byte b : hash) {
				out.append(Character.forDigit((b >> 4) & 0xF, 16));
				out.append(Character.forDigit(b & 0xF, 16));
			}
			return out.toString();
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-1 is not available on this JVM", ex);
		}
	}

}

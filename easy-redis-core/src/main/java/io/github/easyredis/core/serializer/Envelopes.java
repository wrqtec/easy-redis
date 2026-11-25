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
package io.github.easyredis.core.serializer;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;

import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.RedisSerializationException;

/**
 * Strict minimal JSON reader for the top-level fields of an easy-redis envelope. Core
 * carries no JSON dependency, but envelope inspection (cache-NULL detection, Kryo's
 * self-describing read) must never rely on plain substring searches: a payload like
 * {@code {"n":true}} inside a business object must not be mistaken for envelope metadata.
 * This parser tracks string context, escapes and nesting depth, returns only top-level
 * fields and reports nested objects/arrays as {@code null} values so callers can
 * distinguish scalar metadata from payloads.
 *
 * <p>
 * It is intentionally not a general JSON parser: only the exact shapes produced and
 * consumed by easy-redis serializers are accepted.
 *
 * @author Easy Redis contributors
 */
public final class Envelopes {

	private Envelopes() {
	}

	/**
	 * Parse the top-level fields of a JSON object into insertion order. String values are
	 * returned unescaped, numbers/booleans/null as their raw text and nested
	 * objects/arrays as {@code null} (their presence is recorded via the key).
	 * @param bytes the JSON bytes (UTF-8)
	 * @return the top-level fields in document order
	 * @throws RedisSerializationException when the bytes are not a well-formed JSON
	 * object
	 */
	public static LinkedHashMap<String, String> topLevelFields(byte[] bytes) {
		if (bytes == null || bytes.length == 0) {
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"envelope bytes must not be null or empty", null);
		}
		return new Parser(new String(bytes, StandardCharsets.UTF_8)).parseObject();
	}

	/**
	 * Test whether a parsed scalar holds the JSON literal {@code true}.
	 * @param raw the raw scalar text, may be null
	 * @return true when the scalar is exactly {@code true}
	 */
	public static boolean isTrue(String raw) {
		return "true".equals(raw);
	}

	/**
	 * Parse a non-negative integer scalar.
	 * @param raw the raw scalar text, may be null
	 * @return the value or {@code null} when missing or not an integer
	 */
	public static Integer asInt(String raw) {
		if (raw == null) {
			return null;
		}
		try {
			return Integer.valueOf(raw);
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

	private static final class Parser {

		private final String json;

		private int index;

		Parser(String json) {
			this.json = json;
		}

		LinkedHashMap<String, String> parseObject() {
			skipWhitespace();
			expect('{');
			LinkedHashMap<String, String> fields = new LinkedHashMap<>();
			skipWhitespace();
			if (peek() == '}') {
				this.index++;
				expectEnd();
				return fields;
			}
			while (true) {
				skipWhitespace();
				String key = parseString();
				skipWhitespace();
				expect(':');
				skipWhitespace();
				fields.put(key, parseValue());
				skipWhitespace();
				char next = peek();
				if (next == ',') {
					this.index++;
					continue;
				}
				if (next == '}') {
					this.index++;
					expectEnd();
					return fields;
				}
				throw malformed("expected ',' or '}' at top level");
			}
		}

		private String parseValue() {
			char c = peek();
			if (c == '"') {
				return parseString();
			}
			if (c == '{' || c == '[') {
				skipNested();
				return null;
			}
			int start = this.index;
			while (this.index < this.json.length() && ",}".indexOf(this.json.charAt(this.index)) < 0) {
				this.index++;
			}
			String raw = this.json.substring(start, this.index).trim();
			if (raw.isEmpty()) {
				throw malformed("empty value");
			}
			return raw;
		}

		private String parseString() {
			expect('"');
			StringBuilder sb = new StringBuilder();
			while (this.index < this.json.length()) {
				char c = this.json.charAt(this.index++);
				if (c == '"') {
					return sb.toString();
				}
				if (c == '\\') {
					if (this.index >= this.json.length()) {
						throw malformed("unterminated escape");
					}
					char esc = this.json.charAt(this.index++);
					switch (esc) {
						case '"':
						case '\\':
						case '/':
							sb.append(esc);
							break;
						case 'b':
							sb.append('\b');
							break;
						case 'f':
							sb.append('\f');
							break;
						case 'n':
							sb.append('\n');
							break;
						case 'r':
							sb.append('\r');
							break;
						case 't':
							sb.append('\t');
							break;
						case 'u':
							sb.append(parseUnicode());
							break;
						default:
							throw malformed("illegal escape '\\" + esc + "'");
					}
				}
				else {
					sb.append(c);
				}
			}
			throw malformed("unterminated string");
		}

		private char parseUnicode() {
			if (this.index + 4 > this.json.length()) {
				throw malformed("truncated unicode escape");
			}
			try {
				int value = Integer.parseInt(this.json.substring(this.index, this.index + 4), 16);
				this.index += 4;
				return (char) value;
			}
			catch (NumberFormatException ex) {
				throw malformed("illegal unicode escape");
			}
		}

		private void skipNested() {
			// depth counts both bracket kinds; the opening bracket is consumed here
			int depth = 1;
			this.index++;
			boolean inString = false;
			boolean escaped = false;
			while (this.index < this.json.length()) {
				char c = this.json.charAt(this.index++);
				if (inString) {
					if (escaped) {
						escaped = false;
					}
					else if (c == '\\') {
						escaped = true;
					}
					else if (c == '"') {
						inString = false;
					}
					continue;
				}
				if (c == '"') {
					inString = true;
				}
				else if (c == '{' || c == '[') {
					depth++;
				}
				else if (c == '}' || c == ']') {
					depth--;
					if (depth == 0) {
						return;
					}
				}
			}
			throw malformed("unbalanced nested value");
		}

		private void skipWhitespace() {
			while (this.index < this.json.length() && Character.isWhitespace(this.json.charAt(this.index))) {
				this.index++;
			}
		}

		private char peek() {
			if (this.index >= this.json.length()) {
				throw malformed("unexpected end of input");
			}
			return this.json.charAt(this.index);
		}

		private void expect(char expected) {
			if (peek() != expected) {
				throw malformed("expected '" + expected + "'");
			}
			this.index++;
		}

		private void expectEnd() {
			skipWhitespace();
			if (this.index != this.json.length()) {
				throw malformed("trailing content after the top-level object");
			}
		}

		private RedisSerializationException malformed(String detail) {
			return new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_FAILED,
					"malformed envelope JSON at index " + this.index + ": " + detail, null);
		}

	}

}

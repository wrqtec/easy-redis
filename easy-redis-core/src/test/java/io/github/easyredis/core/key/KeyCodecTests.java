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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * @author Easy Redis contributors
 */
class KeyCodecTests {

	@Test
	void sameLogicalKeyProducesSamePhysicalBytesEverywhere() {
		KeyCodec codec = KeyCodec.of("myapp:prod:", "myapp:chan:");
		byte[] first = codec.encode("user:1");
		byte[] second = codec.encode("user:1");
		assertThat(first).isEqualTo("myapp:prod:user:1".getBytes(StandardCharsets.UTF_8));
		assertThat(second).isEqualTo(first).isNotSameAs(first);
	}

	@Test
	void emptyPrefixLeavesKeyUnchanged() {
		KeyCodec codec = KeyCodec.of("", "");
		assertThat(codec.encode("k")).isEqualTo("k".getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void channelUsesIndependentChannelPrefix() {
		KeyCodec codec = KeyCodec.of("key:", "chan:");
		assertThat(codec.encodeChannel("events")).isEqualTo("chan:events".getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void dynamicStrategyIsResolvedPerCall() {
		String[] tenant = { "t1:" };
		int[] resolutions = new int[1];
		KeyCodec codec = KeyCodec.of(() -> {
			resolutions[0]++;
			return tenant[0];
		}, "c:");
		assertThat(codec.encode("k")).isEqualTo("t1:k".getBytes(StandardCharsets.UTF_8));
		tenant[0] = "t2:";
		assertThat(codec.encode("k")).isEqualTo("t2:k".getBytes(StandardCharsets.UTF_8));
		assertThat(resolutions).containsExactly(2);
	}

	@Test
	void nonAsciiAndMalformedSurrogatesMatchJdkUtf8() {
		String[] prefixes = { "", "pre:", "租户:", "\uD800", "\uDC00" };
		String[] keys = { "k", "中文", "😀", "a\uD800b", "a\uDC00b", "a😀b" };
		for (String prefix : prefixes) {
			KeyCodec codec = KeyCodec.of(prefix, "");
			for (String key : keys) {
				assertThat(codec.encode(key)).as("prefix=%s, key=%s", prefix, key)
					.isEqualTo((prefix + key).getBytes(StandardCharsets.UTF_8));
			}
		}
	}

	@Test
	void nullAndEmptyKeysAreRejectedFailFast() {
		KeyCodec codec = KeyCodec.of("", "");
		assertThatIllegalArgumentException().isThrownBy(() -> codec.encode(null));
		assertThatIllegalArgumentException().isThrownBy(() -> codec.encode(""));
		assertThatIllegalArgumentException().isThrownBy(() -> codec.encodePattern(""));
		assertThatIllegalArgumentException().isThrownBy(() -> codec.encodeChannel(""));
	}

	@Test
	void patternKeepsCallerGlobButEscapesPrefix() {
		KeyCodec codec = KeyCodec.of("app[1]:", "");
		assertThat(new String(codec.encodePattern("user:*"), StandardCharsets.UTF_8)).isEqualTo("app\\[1\\]:user:*");
	}

	@Test
	void escapeGlobEscapesAllMetaCharacters() {
		assertThat(KeyCodec.escapeGlob("a*b?c[d]e\\f")).isEqualTo("a\\*b\\?c\\[d\\]e\\\\f");
		assertThat(KeyCodec.escapeGlob("plain")).isEqualTo("plain");
	}

	@Test
	void decodeStripsCurrentPrefixOnly() {
		KeyCodec codec = KeyCodec.of("pre:", "chan:");
		assertThat(codec.decode("pre:k".getBytes(StandardCharsets.UTF_8))).isEqualTo("k");
		assertThat(codec.decode("other:k".getBytes(StandardCharsets.UTF_8))).isEqualTo("other:k");
		assertThat(codec.decodeChannel("chan:ev".getBytes(StandardCharsets.UTF_8))).isEqualTo("ev");
	}

}

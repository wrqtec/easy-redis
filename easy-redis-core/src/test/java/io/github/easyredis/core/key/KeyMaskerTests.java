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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link KeyMasker}.
 *
 * @author Easy Redis contributors
 */
class KeyMaskerTests {

	@Test
	void maskedFormNeverContainsTheFullKey() {
		String key = "order:12345:payment-secret";
		String masked = KeyMasker.mask(key);
		assertThat(masked).doesNotContain(key.substring(3));
		assertThat(masked).startsWith("or*");
	}

	@Test
	void maskingIsDeterministicForCorrelation() {
		assertThat(KeyMasker.mask("session:abc")).isEqualTo(KeyMasker.mask("session:abc"));
		assertThat(KeyMasker.mask("session:abc")).isNotEqualTo(KeyMasker.mask("session:abd"));
	}

	@Test
	void veryShortKeysAreFullyMasked() {
		assertThat(KeyMasker.mask("ab")).startsWith("**");
		assertThat(KeyMasker.mask("a")).startsWith("**");
		assertThat(KeyMasker.mask("ab")).doesNotContain("ab*");
	}

	@Test
	void nullKeyIsRejected() {
		assertThatThrownBy(() -> KeyMasker.mask(null)).isInstanceOf(IllegalArgumentException.class);
	}

}

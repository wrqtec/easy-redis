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

package io.github.easyredis.buildtests.stress;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Input-value contracts for the raw Lettuce comparison boundary. */
class PerformanceBenchmarkTests {

	@Test
	void valueMatchesRawBytesAtScenarioBoundaries() {
		for (int bytes : new int[] { 0, 1, 64, 4096 }) {
			String easyValue = PerformanceBenchmark.value(bytes);
			byte[] rawValue = easyValue.getBytes(StandardCharsets.UTF_8);
			assertThat(easyValue).isEqualTo(String.join("", Collections.nCopies(bytes, "v")));
			assertThat(rawValue).hasSize(bytes);
			assertThat(new String(rawValue, StandardCharsets.UTF_8)).isEqualTo(easyValue);
		}
	}

}

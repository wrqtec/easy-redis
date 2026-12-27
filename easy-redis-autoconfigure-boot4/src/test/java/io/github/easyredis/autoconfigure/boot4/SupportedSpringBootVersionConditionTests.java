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
package io.github.easyredis.autoconfigure.boot4;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SupportedSpringBootVersionConditionTests {

	@Test
	void acceptsBoot4AndRejectsOtherMajorsAndMalformedVersions() {
		assertThatCode(() -> SupportedSpringBootVersionCondition.requireSupportedVersion("4.2.0"))
			.doesNotThrowAnyException();
		assertThatCode(() -> SupportedSpringBootVersionCondition.requireSupportedVersion("4.3.0-SNAPSHOT"))
			.doesNotThrowAnyException();
		for (String version : new String[] { "2.7.18", "3.5.16", "5.0.0", "4..1", "not-a-version", "", " " }) {
			assertThatThrownBy(() -> SupportedSpringBootVersionCondition.requireSupportedVersion(version))
				.isInstanceOf(UnsupportedSpringBootVersionException.class)
				.hasMessageContaining("requires Spring Boot 4.x");
		}
		assertThatThrownBy(() -> SupportedSpringBootVersionCondition.requireSupportedVersion(null))
			.isInstanceOf(UnsupportedSpringBootVersionException.class)
			.hasMessageContaining("unknown Spring Boot version");
	}

	@Test
	void rejectsBoot2AndBoot3AutoConfigurationWithMutualExclusionDiagnostics() {
		for (String className : new String[] { SupportedSpringBootVersionCondition.BOOT2_AUTO_CONFIGURATION,
				SupportedSpringBootVersionCondition.BOOT3_AUTO_CONFIGURATION }) {
			assertThatThrownBy(() -> SupportedSpringBootVersionCondition.requireSupportedVersion("4.2.0",
					(candidate) -> candidate.equals(className)))
				.isInstanceOf(UnsupportedSpringBootVersionException.class)
				.hasMessageContaining(className)
				.hasMessageContaining("mutually exclusive");
		}
	}

}

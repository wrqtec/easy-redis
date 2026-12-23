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
package io.github.easyredis.autoconfigure.boot3;

import org.junit.jupiter.api.Test;

import org.springframework.util.ClassUtils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SupportedSpringBootVersionConditionTests {

	@Test
	void rejectsConflictingBootStartersAndAcceptsAnOrdinaryBoot3Classpath() {
		assertThatCode(
				() -> SupportedSpringBootVersionCondition.requireNoConflictingAutoConfiguration(className -> ClassUtils
					.isPresent(className, SupportedSpringBootVersionCondition.class.getClassLoader())))
			.doesNotThrowAnyException();
		assertConflict("io.github.easyredis.autoconfigure.boot2.EasyRedisAutoConfiguration",
				"easy-redis-spring-boot2-starter");
		assertConflict("io.github.easyredis.autoconfigure.boot4.EasyRedisAutoConfiguration",
				"easy-redis-spring-boot4-starter");
	}

	private static void assertConflict(String className, String starter) {
		assertThatThrownBy(
				() -> SupportedSpringBootVersionCondition.requireNoConflictingAutoConfiguration(className::equals))
			.isInstanceOf(UnsupportedSpringBootVersionException.class)
			.hasMessageContaining("Exclude " + starter)
			.hasMessageContaining("retain easy-redis-spring-boot3-starter");
	}

	@Test
	void acceptsBoot3AndRejectsBoot4UnknownAndMalformedVersions() {
		assertThatCode(() -> SupportedSpringBootVersionCondition.requireSupportedVersion("3.5.16"))
			.doesNotThrowAnyException();
		assertThatCode(() -> SupportedSpringBootVersionCondition.requireSupportedVersion("3.6.0-SNAPSHOT"))
			.doesNotThrowAnyException();
		for (String version : new String[] { "4.2.0", "5.0.0", "3..1", "not-a-version", "", " " }) {
			assertThatThrownBy(() -> SupportedSpringBootVersionCondition.requireSupportedVersion(version))
				.isInstanceOf(UnsupportedSpringBootVersionException.class)
				.hasMessageContaining("Exclude easy-redis-spring-boot3-starter")
				.hasMessageContaining("use easy-redis-spring-boot4-starter");
		}
		assertThatThrownBy(() -> SupportedSpringBootVersionCondition.requireSupportedVersion(null))
			.isInstanceOf(UnsupportedSpringBootVersionException.class)
			.hasMessageContaining("unknown Spring Boot version");
	}

}

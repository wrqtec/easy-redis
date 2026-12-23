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

import java.util.function.Predicate;

import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.autoconfigure.condition.ConditionMessage;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.ClassUtils;

/** Fail-closed runtime guard shared by every public Boot 4 entry point. */
@Order(Ordered.HIGHEST_PRECEDENCE)
final class SupportedSpringBootVersionCondition extends SpringBootCondition {

	static final String BOOT2_AUTO_CONFIGURATION = "io.github.easyredis.autoconfigure.boot2.EasyRedisAutoConfiguration";

	static final String BOOT3_AUTO_CONFIGURATION = "io.github.easyredis.autoconfigure.boot3.EasyRedisAutoConfiguration";

	@Override
	public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
		String version = SpringBootVersion.getVersion();
		requireSupportedVersion(version, (className) -> ClassUtils.isPresent(className, context.getClassLoader()));
		return ConditionOutcome.match(ConditionMessage.of("supported Spring Boot version " + version));
	}

	static void requireSupportedVersion(String version) {
		requireSupportedVersion(version, (className) -> ClassUtils.isPresent(className,
				SupportedSpringBootVersionCondition.class.getClassLoader()));
	}

	static void requireSupportedVersion(String version, Predicate<String> classPresence) {
		if (version == null || version.trim().isEmpty() || majorVersion(version) != 4) {
			throw new UnsupportedSpringBootVersionException(version);
		}
		for (String className : new String[] { BOOT2_AUTO_CONFIGURATION, BOOT3_AUTO_CONFIGURATION }) {
			if (classPresence.test(className)) {
				throw new UnsupportedSpringBootVersionException(version, className);
			}
		}
	}

	private static int majorVersion(String version) {
		String value = version.trim();
		if (!value.matches("[0-9]+(?:\\.[0-9]+)*(?:[-+][0-9A-Za-z.-]+)?")) {
			return -1;
		}
		int separator = value.indexOf('.');
		String major = separator < 0 ? value : value.substring(0, separator);
		try {
			return Integer.parseInt(major);
		}
		catch (NumberFormatException ex) {
			return -1;
		}
	}

}

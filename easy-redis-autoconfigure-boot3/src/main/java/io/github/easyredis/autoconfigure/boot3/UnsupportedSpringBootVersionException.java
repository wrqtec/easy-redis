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

/**
 * Rejects an unsupported runtime before Boot 3 auto-configuration creates beans.
 *
 * @author Easy Redis contributors
 */
public final class UnsupportedSpringBootVersionException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final String detectedVersion;

	UnsupportedSpringBootVersionException(String detectedVersion) {
		super("easy-redis Boot 3 auto-configuration requires Spring Boot 3.x (verified with 3.5.16); detected "
				+ displayVersion(detectedVersion)
				+ ". Exclude easy-redis-spring-boot3-starter and use easy-redis-spring-boot4-starter "
				+ "for Spring Boot 4.x; do not combine easy-redis Boot starters.");
		this.detectedVersion = detectedVersion;
	}

	UnsupportedSpringBootVersionException(String detectedVersion, String conflictingStarter) {
		super("easy-redis Boot starters are mutually exclusive. Exclude " + conflictingStarter
				+ " and retain easy-redis-spring-boot3-starter for Spring Boot 3.x.");
		this.detectedVersion = detectedVersion;
	}

	String getDetectedVersion() {
		return this.detectedVersion;
	}

	private static String displayVersion(String version) {
		return version == null || version.trim().isEmpty() ? "an unknown Spring Boot version" : version;
	}

}

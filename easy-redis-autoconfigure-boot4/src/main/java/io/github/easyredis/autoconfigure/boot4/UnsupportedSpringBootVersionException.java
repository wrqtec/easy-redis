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

/**
 * Rejects an unsupported runtime before Boot 4 auto-configuration creates beans.
 *
 * @author Easy Redis contributors
 */
public final class UnsupportedSpringBootVersionException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final String detectedVersion;

	UnsupportedSpringBootVersionException(String detectedVersion) {
		super("easy-redis Boot 4 auto-configuration requires Spring Boot 4.x (verified with 4.2.0); detected "
				+ displayVersion(detectedVersion)
				+ ". Remove this starter or select the easy-redis starter matching the Spring Boot major version.");
		this.detectedVersion = detectedVersion;
	}

	UnsupportedSpringBootVersionException(String detectedVersion, String conflictingClassName) {
		super("easy-redis Boot 4 detected conflicting auto-configuration " + conflictingClassName + " on Spring Boot "
				+ displayVersion(detectedVersion)
				+ ". Boot 2, Boot 3 and Boot 4 starters are mutually exclusive; remove the other easy-redis Boot starter.");
		this.detectedVersion = detectedVersion;
	}

	String getDetectedVersion() {
		return this.detectedVersion;
	}

	private static String displayVersion(String version) {
		return version == null || version.trim().isEmpty() ? "an unknown Spring Boot version" : version;
	}

}

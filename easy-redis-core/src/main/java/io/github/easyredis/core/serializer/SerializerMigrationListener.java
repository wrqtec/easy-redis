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

/**
 * Metrics hook for serializer format migrations. Implementations must never throw and
 * must never block; they typically increment counters so an ongoing migration (legacy
 * reads draining to zero) is observable.
 *
 * @author Easy Redis contributors
 */
public interface SerializerMigrationListener {

	/**
	 * A payload written in a legacy (readable but no longer written) format version was
	 * read successfully.
	 * @param serializerId the serializer id
	 * @param formatVersion the legacy version that was read
	 */
	default void onLegacyFormatRead(String serializerId, int formatVersion) {
	}

	/**
	 * A payload whose format version is not in the read whitelist was rejected. Unknown
	 * formats are never guessed.
	 * @param serializerId the serializer id
	 * @param formatVersion the rejected version
	 */
	default void onRejectedFormat(String serializerId, int formatVersion) {
	}

}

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

import java.util.Collections;
import java.util.SortedSet;
import java.util.TreeSet;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.RedisSerializationException;

/**
 * Explicit serializer format-migration policy: writes always use {@code writeVersion},
 * reads accept exactly the whitelisted {@code readVersions} ("old format read-only + new
 * format write"). The whitelist must contain the write version. Versions outside the
 * whitelist are rejected — unknown formats are never guessed. Legacy reads are reported
 * through the {@link SerializerMigrationListener} so migration progress and rollback
 * safety are measurable: rolling back to a build that cannot read the new format is only
 * safe once legacy reads have drained to zero.
 *
 * @author Easy Redis contributors
 */
public final class SerializerMigrationPolicy {

	private final int writeVersion;

	private final SortedSet<Integer> readVersions;

	private final SerializerMigrationListener listener;

	private SerializerMigrationPolicy(int writeVersion, SortedSet<Integer> readVersions,
			SerializerMigrationListener listener) {
		this.writeVersion = writeVersion;
		this.readVersions = Collections.unmodifiableSortedSet(readVersions);
		this.listener = listener;
	}

	/**
	 * The strict policy: read and write exactly one version.
	 * @param formatVersion the only supported version
	 * @return a policy without any migration window
	 */
	public static SerializerMigrationPolicy strict(int formatVersion) {
		SortedSet<Integer> versions = new TreeSet<>();
		versions.add(formatVersion);
		return new SerializerMigrationPolicy(formatVersion, versions, null);
	}

	/**
	 * A migration window: write {@code writeVersion} while still reading the whitelisted
	 * legacy versions.
	 * @param writeVersion the version written from now on
	 * @param readVersions the read whitelist, must contain {@code writeVersion}
	 * @param listener the migration metrics listener, may be null
	 * @return an immutable policy
	 */
	public static SerializerMigrationPolicy migrating(int writeVersion, SortedSet<Integer> readVersions,
			SerializerMigrationListener listener) {
		if (readVersions == null || readVersions.isEmpty()) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, null,
					"read version whitelist must not be empty", null);
		}
		if (!readVersions.contains(writeVersion)) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, null,
					"read version whitelist " + readVersions + " must contain the write version " + writeVersion, null);
		}
		return new SerializerMigrationPolicy(writeVersion, new TreeSet<>(readVersions), listener);
	}

	/**
	 * Validate an incoming envelope version against the read whitelist and report legacy
	 * reads.
	 * @param serializerId the serializer id (for metrics and error messages)
	 * @param version the envelope format version
	 * @throws RedisSerializationException when the version is not readable
	 */
	public void checkReadable(String serializerId, int version) {
		if (!this.readVersions.contains(version)) {
			notifyRejected(serializerId, version);
			throw new RedisSerializationException(EasyRedisErrorCode.SERIALIZATION_UNSUPPORTED,
					"envelope format version " + version + " is not in the read whitelist " + this.readVersions
							+ " of serializer '" + serializerId + "'; unknown formats are never guessed",
					null);
		}
		if (version != this.writeVersion) {
			notifyLegacy(serializerId, version);
		}
	}

	/**
	 * The version written by the owning serializer.
	 * @return the write version
	 */
	public int getWriteVersion() {
		return this.writeVersion;
	}

	/**
	 * The read whitelist.
	 * @return an immutable sorted set
	 */
	public SortedSet<Integer> getReadVersions() {
		return this.readVersions;
	}

	private void notifyLegacy(String serializerId, int version) {
		if (this.listener != null) {
			try {
				this.listener.onLegacyFormatRead(serializerId, version);
			}
			catch (Throwable ignored) {
				// metrics must never break reads
			}
		}
	}

	private void notifyRejected(String serializerId, int version) {
		if (this.listener != null) {
			try {
				this.listener.onRejectedFormat(serializerId, version);
			}
			catch (Throwable ignored) {
				// metrics must never break reads
			}
		}
	}

}

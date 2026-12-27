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
package io.github.easyredis.bloom;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

/** SHA-256 double hashing with defined 64-bit overflow and non-negative offsets. */
final class BloomHashes {

	private BloomHashes() {
	}

	static long[] offsets(byte[] value, BloomFilterMetadata metadata) {
		try {
			byte[] digest = MessageDigest.getInstance(BloomFilterMetadata.HASH_ALGORITHM).digest(value);
			ByteBuffer buffer = ByteBuffer.wrap(digest);
			long first = buffer.getLong();
			long second = buffer.getLong() | 1L;
			long[] offsets = new long[metadata.getNumHashFunctions()];
			for (int index = 0; index < offsets.length; index++) {
				long mixed = first + index * second;
				offsets[index] = Math.floorMod(mixed, metadata.getNumBits());
			}
			return offsets;
		}
		catch (GeneralSecurityException ex) {
			throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "SHA-256 is unavailable", ex);
		}
	}

}

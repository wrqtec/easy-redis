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

/** Explicit, resumable online rebuild protocol. */
public interface BloomFilterRebuild {

	/** Create or resume the candidate within the transient memory bound. */
	BloomFilterState begin(long maxTotalBitmapBytes);

	/** Enable active and candidate writes before backfilling source data. */
	BloomFilterState startDualWrite();

	/** Add one source entry to the candidate; call only after startDualWrite. */
	long addCandidate(String value);

	/** Add one source entry to the candidate; call only after startDualWrite. */
	long addCandidate(byte[] value);

	BloomFilterState candidateReady();

	BloomFilterState prepareSwitch();

	/** Atomically make the candidate active and return its metadata. */
	BloomFilterMetadata switchActive();

	/** Wait for the configured old-reader grace and delete the inactive bitmap. */
	BloomFilterState awaitRetirement();

	/** Abort before CAS without changing the active bitmap. */
	BloomFilterState abortBeforeSwitch();

	BloomFilterState getState();

}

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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Resumable controller for the server-side Bloom rebuild state machine. */
final class RedisBloomFilterRebuild implements BloomFilterRebuild {

	private final RedisBloomFilter filter;

	private final long expectedInsertions;

	private final double falsePositiveProbability;

	private final Duration readGrace;

	RedisBloomFilterRebuild(RedisBloomFilter filter, long expectedInsertions, double falsePositiveProbability,
			Duration readGrace) {
		this.filter = filter;
		this.expectedInsertions = expectedInsertions;
		this.falsePositiveProbability = falsePositiveProbability;
		this.readGrace = readGrace;
	}

	@Override
	public BloomFilterState begin(long maxTotalBitmapBytes) {
		if (maxTotalBitmapBytes <= 0) {
			throw new BloomUsageException("maxTotalBitmapBytes must be positive");
		}
		this.filter.refresh();
		BloomFilterMetadata target = new BloomFilterMetadata(BloomFilterSettings.of(this.expectedInsertions,
				this.falsePositiveProbability, this.filter.getMetadata().getGeneration() + 1));
		List<Object> args = new ArrayList<>();
		args.add(target.getExpectedInsertions());
		args.add(Double.toString(target.getFalsePositiveProbability()));
		args.add(target.getNumBits());
		args.add(target.getNumHashFunctions());
		args.add(maxTotalBitmapBytes);
		String reply = this.filter.executeRebuild(BloomScripts.BEGIN_SCRIPT, args);
		if ("7".equals(reply)) {
			throw new BloomUsageException("active and candidate bitmaps exceed maxTotalBitmapBytes");
		}
		requireZero("begin", reply);
		this.filter.refresh();
		return this.filter.getState();
	}

	@Override
	public BloomFilterState startDualWrite() {
		requireZero("startDualWrite", this.filter.executeRebuild(BloomScripts.DUAL_SCRIPT, new ArrayList<>()));
		this.filter.refresh();
		return this.filter.getState();
	}

	@Override
	public long addCandidate(byte[] value) {
		if (value == null) {
			throw new BloomUsageException("value must not be null");
		}
		if (this.filter.getState() != BloomFilterState.DUAL_WRITING) {
			throw new BloomUsageException("candidate backfill requires DUAL_WRITING");
		}
		BloomFilterMetadata candidate = this.filter.candidateMetadata();
		if (candidate == null) {
			throw new BloomRebuildException("candidate metadata is unavailable during DUAL_WRITING");
		}
		List<Object> args = RedisBloomFilter.configArgs(candidate);
		for (long offset : BloomHashes.offsets(value, candidate)) {
			args.add(offset);
		}
		String reply = this.filter.executeRebuild(BloomScripts.BACKFILL_SCRIPT, args);
		checkStateReply("addCandidate", reply);
		String[] parts = reply.split(" ", -1);
		if (parts.length != 2) {
			throw new BloomRebuildException("malformed candidate backfill reply");
		}
		try {
			return Long.parseLong(parts[1]);
		}
		catch (NumberFormatException ex) {
			throw new BloomRebuildException("malformed candidate insertion estimate", ex);
		}
	}

	@Override
	public long addCandidate(String value) {
		if (value == null) {
			throw new BloomUsageException("value must not be null");
		}
		return addCandidate(value.getBytes(StandardCharsets.UTF_8));
	}

	@Override
	public BloomFilterState candidateReady() {
		requireZero("candidateReady", this.filter.executeRebuild(BloomScripts.READY_SCRIPT, new ArrayList<>()));
		this.filter.refresh();
		return this.filter.getState();
	}

	@Override
	public BloomFilterState prepareSwitch() {
		requireZero("prepareSwitch", this.filter.executeRebuild(BloomScripts.PREPARE_SWITCH_SCRIPT, new ArrayList<>()));
		this.filter.refresh();
		return this.filter.getState();
	}

	@Override
	public BloomFilterMetadata switchActive() {
		String reply = this.filter.executeRebuild(BloomScripts.SWITCH_SCRIPT,
				Arrays.<Object>asList(this.readGrace.toMillis()));
		if ("7".equals(reply)) {
			throw new BloomUsageException("readGrace must be positive");
		}
		requireZero("switchActive", reply);
		this.filter.refresh();
		return this.filter.getMetadata();
	}

	@Override
	public BloomFilterState awaitRetirement() {
		long deadline = System.nanoTime() + this.readGrace.toNanos() + Duration.ofSeconds(5).toNanos();
		while (System.nanoTime() < deadline) {
			String reply = this.filter.executeRebuild(BloomScripts.FINISH_SCRIPT, new ArrayList<>());
			if ("0".equals(reply)) {
				this.filter.refresh();
				return BloomFilterState.ACTIVE;
			}
			if (!reply.startsWith("WAIT ")) {
				checkStateReply("awaitRetirement", reply);
				throw new BloomRebuildException("malformed retirement reply");
			}
			long remaining;
			try {
				remaining = Long.parseLong(reply.substring(5));
			}
			catch (NumberFormatException ex) {
				throw new BloomRebuildException("malformed retirement reply", ex);
			}
			if (remaining < 0) {
				throw new BloomRebuildException("negative retirement grace");
			}
			try {
				Thread.sleep(Math.max(1, Math.min(50, remaining)));
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new BloomRebuildException("interrupted while waiting for old readers", ex);
			}
		}
		throw new BloomRebuildException("timed out waiting for old Bloom readers to retire");
	}

	@Override
	public BloomFilterState abortBeforeSwitch() {
		requireZero("abortBeforeSwitch", this.filter.executeRebuild(BloomScripts.ABORT_SCRIPT, new ArrayList<>()));
		this.filter.refresh();
		return this.filter.getState();
	}

	@Override
	public BloomFilterState getState() {
		return this.filter.getState();
	}

	private static void requireZero(String operation, String reply) {
		checkStateReply(operation, reply);
		if (!"0".equals(reply)) {
			throw new BloomRebuildException("unexpected " + operation + " reply: " + reply);
		}
	}

	private static void checkStateReply(String operation, String reply) {
		if ("2".equals(reply)) {
			throw new BloomConfigurationException("candidate Bloom metadata changed during " + operation);
		}
		if ("6".equals(reply)) {
			throw new BloomRebuildException("Bloom rebuild is not in the required state for " + operation);
		}
		if ("3".equals(reply) || "4".equals(reply)) {
			throw new BloomRebuildException("Bloom metadata requires refresh before " + operation);
		}
	}

}

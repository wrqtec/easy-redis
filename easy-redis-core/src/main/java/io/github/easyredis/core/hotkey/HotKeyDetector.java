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
package io.github.easyredis.core.hotkey;

import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.github.easyredis.core.config.HotKeySettings;
import io.github.easyredis.core.key.KeyCodec;

/**
 * Bounded ten-bucket sliding-window detector. Only sampled calls encode the physical key
 * and calculate HMAC. Raw keys exist only on the caller stack; retained maps contain HMAC
 * strings exclusively. A full bucket rejects new identities until its next rotation.
 *
 * @author Easy Redis contributors
 */
public final class HotKeyDetector implements HotKeyView, AutoCloseable {

	private static final int BUCKET_COUNT = 10;

	private final HotKeySettings settings;

	private final Bucket[] buckets;

	private final long bucketMillis;

	private final ThreadLocal<Mac> macs;

	private final LongSupplier clock;

	private final LongAdder commands = new LongAdder();

	private final LongAdder sampled = new LongAdder();

	private final LongAdder dropped = new LongAdder();

	private volatile boolean closed;

	/**
	 * Create a detector. Disabled settings do not initialize HMAC state.
	 * @param settings validated settings
	 */
	public HotKeyDetector(HotKeySettings settings) {
		this(settings, System::currentTimeMillis);
	}

	HotKeyDetector(HotKeySettings settings, LongSupplier clock) {
		this.settings = settings;
		this.clock = clock;
		this.bucketMillis = settings.getWindow().toMillis() / BUCKET_COUNT;
		this.buckets = new Bucket[BUCKET_COUNT];
		for (int index = 0; index < BUCKET_COUNT; index++) {
			this.buckets[index] = new Bucket();
		}
		this.macs = new ThreadLocal<>();
	}

	/**
	 * Record one keyed command. This is an observability entry, not a command-execution
	 * gate: sampling never changes the Redis result.
	 * @param keyCodec codec used by the command, including dynamic namespace prefixing
	 * @param logicalKey raw logical key, used only on this call stack
	 */
	public void record(KeyCodec keyCodec, String logicalKey) {
		if (this.closed || !this.settings.isEnabled() || keyCodec == null || logicalKey == null) {
			return;
		}
		this.commands.increment();
		if (this.settings.getSampleRate() < 1
				&& ThreadLocalRandom.current().nextDouble() >= this.settings.getSampleRate()) {
			return;
		}
		String hmac = hmac(keyCodec.encode(logicalKey));
		long epoch = this.clock.getAsLong() / this.bucketMillis;
		this.sampled.increment();
		this.buckets[(int) Math.floorMod(epoch, BUCKET_COUNT)].record(epoch, hmac);
	}

	@Override
	public boolean isEnabled() {
		return this.settings.isEnabled() && !this.closed;
	}

	@Override
	public long commandCount() {
		return this.commands.sum();
	}

	@Override
	public long sampledCount() {
		return this.sampled.sum();
	}

	@Override
	public long droppedCount() {
		return this.dropped.sum();
	}

	@Override
	public long trackedKeyCount() {
		long currentEpoch = this.clock.getAsLong() / this.bucketMillis;
		long total = 0;
		for (Bucket bucket : this.buckets) {
			total += bucket.activeSize(currentEpoch);
		}
		return total;
	}

	@Override
	public HotKeySnapshot snapshot() {
		long now = this.clock.getAsLong();
		if (!this.settings.isEnabled()) {
			return HotKeySnapshot.empty(now);
		}
		long currentEpoch = now / this.bucketMillis;
		Map<String, Long> counts = new HashMap<>();
		for (int index = 0; index < BUCKET_COUNT; index++) {
			this.buckets[index].addActiveCounts(currentEpoch, counts);
		}
		List<HotKeyEntry> entries = new ArrayList<>();
		for (Map.Entry<String, Long> entry : counts.entrySet()) {
			if (entry.getValue() >= this.settings.getMinSampleCount()) {
				entries.add(new HotKeyEntry(entry.getKey(), entry.getValue(), this.settings.getSampleRate()));
			}
		}
		entries.sort(
				Comparator.comparingLong(HotKeyEntry::getSampledCount).reversed().thenComparing(HotKeyEntry::getHmac));
		if (entries.size() > this.settings.getTopN()) {
			entries = new ArrayList<>(entries.subList(0, this.settings.getTopN()));
		}
		return new HotKeySnapshot(now - this.settings.getWindow().toMillis(), now, this.commands.sum(),
				this.sampled.sum(), this.dropped.sum(), counts.size(), Collections.unmodifiableList(entries));
	}

	@Override
	public void close() {
		this.closed = true;
		this.macs.remove();
		for (Bucket bucket : this.buckets) {
			bucket.clear();
		}
	}

	private String hmac(byte[] physicalKey) {
		try {
			Mac mac = this.macs.get();
			if (mac == null) {
				mac = Mac.getInstance("HmacSHA256");
				char[] secret = this.settings.getHmacSecret();
				java.nio.ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(secret));
				byte[] secretBytes = new byte[encoded.remaining()];
				encoded.get(secretBytes);
				mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
				java.util.Arrays.fill(secretBytes, (byte) 0);
				java.util.Arrays.fill(secret, '\0');
				this.macs.set(mac);
			}
			return hex(mac.doFinal(physicalKey));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA256 is required by the Java platform", ex);
		}
	}

	private static String hex(byte[] value) {
		char[] digits = "0123456789abcdef".toCharArray();
		char[] result = new char[value.length * 2];
		for (int index = 0; index < value.length; index++) {
			int unsigned = value[index] & 0xff;
			result[index * 2] = digits[unsigned >>> 4];
			result[index * 2 + 1] = digits[unsigned & 0x0f];
		}
		return new String(result);
	}

	private final class Bucket {

		private long epoch = Long.MIN_VALUE;

		private final Map<String, long[]> counts = new HashMap<>();

		synchronized void record(long observationEpoch, String hmac) {
			if (HotKeyDetector.this.closed || observationEpoch <= currentEpoch() - BUCKET_COUNT) {
				return;
			}
			prepare(observationEpoch);
			long[] count = this.counts.get(hmac);
			if (count == null) {
				if (this.counts.size() >= HotKeyDetector.this.settings.getMaxTrackedKeysPerBucket()) {
					HotKeyDetector.this.dropped.increment();
					return;
				}
				count = new long[1];
				this.counts.put(hmac, count);
			}
			count[0]++;
		}

		synchronized int activeSize(long observationEpoch) {
			return isActive(observationEpoch) ? this.counts.size() : 0;
		}

		synchronized void addActiveCounts(long observationEpoch, Map<String, Long> target) {
			if (!isActive(observationEpoch)) {
				return;
			}
			for (Map.Entry<String, long[]> entry : this.counts.entrySet()) {
				target.merge(entry.getKey(), entry.getValue()[0], Long::sum);
			}
		}

		synchronized void clear() {
			this.counts.clear();
			this.epoch = Long.MIN_VALUE;
		}

		private boolean isActive(long observationEpoch) {
			return this.epoch >= 0 && this.epoch > observationEpoch - BUCKET_COUNT && this.epoch <= observationEpoch;
		}

		private long currentEpoch() {
			return HotKeyDetector.this.clock.getAsLong() / HotKeyDetector.this.bucketMillis;
		}

		private void prepare(long observationEpoch) {
			if (this.epoch != observationEpoch) {
				this.counts.clear();
				this.epoch = observationEpoch;
			}
		}

	}

}

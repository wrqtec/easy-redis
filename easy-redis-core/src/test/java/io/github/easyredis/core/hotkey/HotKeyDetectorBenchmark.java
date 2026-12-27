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

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import io.github.easyredis.core.config.HotKeySettings;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.key.KeyPrefixStrategy;

/**
 * Opt-in, dependency-free detector micro-benchmark. This is intentionally not presented
 * as a JMH-quality result; it records the exact environment and command used for each run
 * in the observability runbook.
 *
 * @author Easy Redis contributors
 */
class HotKeyDetectorBenchmark {

	private static final String[] KEYS = new String[64];

	static {
		for (int index = 0; index < KEYS.length; index++) {
			KEYS[index] = "benchmark:" + (index % 8) + ':' + index;
		}
	}

	@Test
	void recordThroughputAndAllocatedBytes() {
		Assumptions.assumeTrue(Boolean.getBoolean("easyredis.hotkey.benchmark"),
				"set -Deasyredis.hotkey.benchmark=true to run the opt-in benchmark");
		int iterations = Integer.getInteger("easyredis.hotkey.benchmark.iterations", 1_000_000);
		Result disabled = measure("disabled", HotKeySettings.defaults(), iterations);
		Result sampled = measure("sample-0.01", settings(0.01), iterations);
		Result full = measure("sample-1.0", settings(1), iterations);
		print(disabled, disabled);
		print(sampled, disabled);
		print(full, disabled);
	}

	private static Result measure(String name, HotKeySettings settings, int iterations) {
		KeyCodec codec = KeyCodec.of(KeyPrefixStrategy.fixed("benchmark:"), "channels:");
		com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
		Assumptions.assumeTrue(threads.isThreadAllocatedMemorySupported());
		try (HotKeyDetector detector = new HotKeyDetector(settings)) {
			for (int index = 0; index < Math.min(100_000, iterations); index++) {
				detector.record(codec, KEYS[index & (KEYS.length - 1)]);
			}
			long allocatedBefore = threads.getThreadAllocatedBytes(Thread.currentThread().getId());
			long start = System.nanoTime();
			for (int index = 0; index < iterations; index++) {
				detector.record(codec, KEYS[index & (KEYS.length - 1)]);
			}
			long elapsed = System.nanoTime() - start;
			long allocated = threads.getThreadAllocatedBytes(Thread.currentThread().getId()) - allocatedBefore;
			return new Result(name, iterations, elapsed, allocated, detector.sampledCount());
		}
	}

	private static void print(Result result, Result baseline) {
		double nanosPerOperation = (double) result.elapsed / result.iterations;
		double bytesPerOperation = (double) result.allocated / result.iterations;
		double baselineBytes = (double) baseline.allocated / baseline.iterations;
		System.out.printf(Locale.ROOT,
				"hotkey-benchmark mode=%s ops/sec=%.0f ns/op=%.2f bytes/op=%.2f extra-bytes/op=%.2f "
						+ "measured-samples=%d%n",
				result.name, result.iterations * 1_000_000_000.0 / result.elapsed, nanosPerOperation, bytesPerOperation,
				bytesPerOperation - baselineBytes, result.sampled);
	}

	private static HotKeySettings settings(double sampleRate) {
		return HotKeySettings.builder()
			.enabled(true)
			.sampleRate(sampleRate)
			.window(Duration.ofSeconds(10))
			.minSampleCount(1)
			.hmacSecret("0123456789abcdef-benchmark-secret".toCharArray())
			.build();
	}

	private static final class Result {

		private final String name;

		private final int iterations;

		private final long elapsed;

		private final long allocated;

		private final long sampled;

		private Result(String name, int iterations, long elapsed, long allocated, long sampled) {
			this.name = name;
			this.iterations = iterations;
			this.elapsed = elapsed;
			this.allocated = allocated;
			this.sampled = sampled;
		}

	}

}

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
package io.github.easyredis.monitor;

import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.core.hotkey.HotKeyView;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in microbenchmark for local collection CPU/allocation, not an end-to-end SLA. */
class MonitorOverheadBenchmark {

	private static final String INFO = "# Server\r\nredis_version:7.2.0\r\nredis_mode:standalone\r\n"
			+ "role:master\r\nconnected_clients:12\r\nused_memory:1048576\r\nused_memory_rss:2097152\r\n"
			+ "maxmemory:4194304\r\nmem_fragmentation_ratio:1.25\r\ninstantaneous_ops_per_sec:321\r\n"
			+ "total_commands_processed:123456\r\nkeyspace_hits:1000\r\nkeyspace_misses:20\r\n"
			+ "master_link_status:up\r\n# Keyspace\r\ndb0:keys=42,expires=8,avg_ttl=1000\r\n";

	private static long blackhole;

	@Test
	@EnabledIfSystemProperty(named = "easyredis.monitor.benchmark", matches = "true")
	void measureLocalCollectionOverhead() {
		RedisInfoParser parser = new RedisInfoParser();
		for (int i = 0; i < 20000; i++) {
			blackhole += parser.parse(INFO).getNumbers().size();
		}
		measure("info-parse", 100000, () -> blackhole += parser.parse(INFO).getNumbers().size());

		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		for (int i = 0; i < 100; i++) {
			Timer.builder("easyredis.command.duration")
				.tag("instance", "orders")
				.tag("command", "CMD" + i)
				.register(registry)
				.record(1, TimeUnit.MILLISECONDS);
			Counter.builder("easyredis.command.slow")
				.tag("instance", "orders")
				.tag("command", "CMD" + i)
				.register(registry)
				.increment();
		}
		MicrometerClientMetricsSource source = new MicrometerClientMetricsSource(registry, "orders",
				HotKeyView.disabled());
		for (int i = 0; i < 2000; i++) {
			blackhole += source.read().getSamples().size();
		}
		measure("client-read-200-meters", 10000, () -> blackhole += source.read().getSamples().size());
		assertThat(blackhole).isPositive();
	}

	private static void measure(String name, int iterations, Runnable operation) {
		com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
		long threadId = Thread.currentThread().getId();
		boolean allocationSupported = threads.isThreadAllocatedMemorySupported();
		if (allocationSupported && !threads.isThreadAllocatedMemoryEnabled()) {
			threads.setThreadAllocatedMemoryEnabled(true);
		}
		long allocatedBefore = allocationSupported ? threads.getThreadAllocatedBytes(threadId) : 0;
		long started = System.nanoTime();
		for (int i = 0; i < iterations; i++) {
			operation.run();
		}
		long elapsed = System.nanoTime() - started;
		long allocated = allocationSupported ? threads.getThreadAllocatedBytes(threadId) - allocatedBefore : -1;
		double nanosPerOperation = (double) elapsed / iterations;
		System.out.printf(Locale.ROOT,
				"MONITOR_BENCHMARK mode=%s iterations=%d opsPerSecond=%.3f nsPerOp=%.3f allocatedBytesPerOp=%.3f%n",
				name, iterations, iterations * 1_000_000_000.0 / elapsed, nanosPerOperation,
				allocated < 0 ? -1 : (double) allocated / iterations);
	}

}

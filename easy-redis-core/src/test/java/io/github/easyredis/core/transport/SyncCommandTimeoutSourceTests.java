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
package io.github.easyredis.core.transport;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.StatusOutput;
import io.lettuce.core.protocol.Command;
import io.lettuce.core.protocol.CommandExpiryWriter;
import io.lettuce.core.protocol.CommandType;
import io.lettuce.core.RedisChannelWriter;
import io.lettuce.core.resource.ClientResources;
import io.netty.util.concurrent.EventExecutorGroup;
import io.netty.util.Timer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the internal timeout-source contract used by both supported Lettuce lines. A
 * synchronous facade and built-in managed asynchronous dispatch skip Lettuce protocol
 * scheduling; unmarked commands retain the protocol expiry schedule.
 *
 * @author Easy Redis contributors
 */
class SyncCommandTimeoutSourceTests {

	@Test
	void synchronousMarkerIsNestedAndRestored() {
		SyncCommandTimeoutSource source = new SyncCommandTimeoutSource(Duration.ofNanos(1234));
		assertThat(source.getTimeout(null)).isEqualTo(1234);
		assertThat(source.getTimeUnit()).isEqualTo(TimeUnit.NANOSECONDS);

		boolean outer = SyncCommandTimeoutSource.enterSynchronous();
		try {
			assertThat(outer).isFalse();
			assertThat(source.getTimeout(null)).isEqualTo(-1);
			assertThat(CompletableFuture.supplyAsync(() -> source.getTimeout(null)).join()).isEqualTo(1234);
			boolean nested = SyncCommandTimeoutSource.enterSynchronous();
			try {
				assertThat(nested).isTrue();
				assertThat(source.getTimeout(null)).isEqualTo(-1);
			}
			finally {
				SyncCommandTimeoutSource.exitSynchronous(nested);
			}
			assertThat(source.getTimeout(null)).isEqualTo(-1);
		}
		finally {
			SyncCommandTimeoutSource.exitSynchronous(outer);
		}

		assertThat(source.getTimeout(null)).isEqualTo(1234);
	}

	@Test
	void managedAsyncMarkerIsNestedRestoredAndIndependentOfSyncMarker() {
		SyncCommandTimeoutSource source = new SyncCommandTimeoutSource(Duration.ofSeconds(5));

		boolean managed = SyncCommandTimeoutSource.enterManagedAsync();
		try {
			assertThat(managed).isFalse();
			assertThat(source.getTimeout(null)).isEqualTo(-1);
			boolean nestedManaged = SyncCommandTimeoutSource.enterManagedAsync();
			try {
				assertThat(nestedManaged).isTrue();
				boolean sync = SyncCommandTimeoutSource.enterSynchronous();
				try {
					assertThat(source.getTimeout(null)).isEqualTo(-1);
				}
				finally {
					SyncCommandTimeoutSource.exitSynchronous(sync);
				}
				// Managed async marker still active after leaving nested sync marker.
				assertThat(source.getTimeout(null)).isEqualTo(-1);
			}
			finally {
				SyncCommandTimeoutSource.exitManagedAsync(nestedManaged);
			}
			assertThat(source.getTimeout(null)).isEqualTo(-1);
		}
		finally {
			SyncCommandTimeoutSource.exitManagedAsync(managed);
		}
		assertThat(source.getTimeout(null)).isEqualTo(Duration.ofSeconds(5).toNanos());

		// Sync marker also composes with an outer managed marker without cross-clearing.
		managed = SyncCommandTimeoutSource.enterManagedAsync();
		boolean sync = SyncCommandTimeoutSource.enterSynchronous();
		SyncCommandTimeoutSource.exitManagedAsync(managed);
		try {
			// Leaving managed while still in sync: sync marker keeps timeout suppressed.
			assertThat(source.getTimeout(null)).isEqualTo(-1);
		}
		finally {
			SyncCommandTimeoutSource.exitSynchronous(sync);
		}
		assertThat(source.getTimeout(null)).isEqualTo(Duration.ofSeconds(5).toNanos());
	}

	@Test
	void expiryWriterDoesNotScheduleManagedAsyncCommands() {
		AtomicInteger schedules = new AtomicInteger();
		SyncCommandTimeoutSource source = new SyncCommandTimeoutSource(Duration.ofSeconds(1));
		ClientOptions options = ClientOptions.builder()
			.timeoutOptions(TimeoutOptions.builder().timeoutSource(source).build())
			.build();
		CommandExpiryWriter writer = new CommandExpiryWriter(channelWriter(), options, clientResources(schedules));

		Command<String, String, String> managed = command();
		boolean marker = SyncCommandTimeoutSource.enterManagedAsync();
		try {
			writer.write(managed);
		}
		finally {
			SyncCommandTimeoutSource.exitManagedAsync(marker);
		}
		assertThat(schedules).hasValue(0);
		managed.complete();

		Command<String, String, String> unmarkedAsync = command();
		writer.write(unmarkedAsync);
		assertThat(schedules).hasValue(1);
		unmarkedAsync.complete();
		writer.close();
		assertThat(schedules).hasValue(1);
	}

	@Test
	void expiryWriterSchedulesOnlyAsynchronousCommands() {
		AtomicInteger schedules = new AtomicInteger();
		SyncCommandTimeoutSource source = new SyncCommandTimeoutSource(Duration.ofSeconds(1));
		ClientOptions options = ClientOptions.builder()
			.timeoutOptions(TimeoutOptions.builder().timeoutSource(source).build())
			.build();
		CommandExpiryWriter writer = new CommandExpiryWriter(channelWriter(), options, clientResources(schedules));

		Command<String, String, String> synchronous = command();
		boolean marker = SyncCommandTimeoutSource.enterSynchronous();
		try {
			writer.write(synchronous);
		}
		finally {
			SyncCommandTimeoutSource.exitSynchronous(marker);
		}
		synchronous.complete();
		assertThat(schedules).hasValue(0);

		Command<String, String, String> asynchronous = command();
		writer.write(asynchronous);
		assertThat(schedules).hasValue(1);
		asynchronous.complete();
		writer.close();
		assertThat(schedules).hasValue(1);
	}

	private static Command<String, String, String> command() {
		return new Command<>(CommandType.SET, new StatusOutput<>(StringCodec.UTF8));
	}

	private static RedisChannelWriter channelWriter() {
		return (RedisChannelWriter) Proxy.newProxyInstance(SyncCommandTimeoutSourceTests.class.getClassLoader(),
				new Class<?>[] { RedisChannelWriter.class }, (proxy, method, args) -> {
					if (method.getName().equals("write") && args != null && args.length == 1) {
						return args[0];
					}
					return defaultValue(method.getReturnType());
				});
	}

	private static ClientResources clientResources(AtomicInteger schedules) {
		Object executor = Proxy.newProxyInstance(SyncCommandTimeoutSourceTests.class.getClassLoader(),
				new Class<?>[] { EventExecutorGroup.class }, (proxy, method, args) -> {
					if (method.getName().equals("schedule")) {
						schedules.incrementAndGet();
						return Proxy.newProxyInstance(SyncCommandTimeoutSourceTests.class.getClassLoader(),
								new Class<?>[] { java.util.concurrent.ScheduledFuture.class },
								(p, m, a) -> defaultValue(m.getReturnType()));
					}
					return defaultValue(method.getReturnType());
				});
		Object timer = Proxy.newProxyInstance(SyncCommandTimeoutSourceTests.class.getClassLoader(),
				new Class<?>[] { Timer.class }, (proxy, method, args) -> {
					if (method.getName().equals("newTimeout")) {
						schedules.incrementAndGet();
						return Proxy.newProxyInstance(SyncCommandTimeoutSourceTests.class.getClassLoader(),
								new Class<?>[] { io.netty.util.Timeout.class },
								(p, m, a) -> defaultValue(m.getReturnType()));
					}
					return defaultValue(method.getReturnType());
				});
		return (ClientResources) Proxy.newProxyInstance(SyncCommandTimeoutSourceTests.class.getClassLoader(),
				new Class<?>[] { ClientResources.class }, (proxy, method, args) -> {
					if (method.getName().equals("eventExecutorGroup")) {
						return executor;
					}
					if (method.getName().equals("timer")) {
						return timer;
					}
					return defaultValue(method.getReturnType());
				});
	}

	private static Object defaultValue(Class<?> type) {
		if (!type.isPrimitive()) {
			return null;
		}
		if (type == boolean.class) {
			return false;
		}
		if (type == long.class) {
			return 0L;
		}
		if (type == int.class) {
			return 0;
		}
		if (type == double.class) {
			return 0D;
		}
		if (type == float.class) {
			return 0F;
		}
		if (type == short.class) {
			return (short) 0;
		}
		if (type == byte.class) {
			return (byte) 0;
		}
		if (type == char.class) {
			return (char) 0;
		}
		return null;
	}

}

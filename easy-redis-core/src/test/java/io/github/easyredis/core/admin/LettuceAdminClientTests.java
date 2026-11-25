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
package io.github.easyredis.core.admin;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.admin.EasyRedisAdminClient.ScanSession;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.exception.AdminOperationDisabledException;
import io.github.easyredis.core.exception.AuditUnavailableException;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.transport.BlockingCommandPool;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link LettuceAdminClient}: gating, audit INTENT/OUTCOME semantics and
 * argument masking. The Redis side is faked with JDK proxies — no server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceAdminClientTests {

	private final List<AuditEvent> events = new ArrayList<>();

	private final List<String> invokedCommands = new ArrayList<>();

	private final AuditEventSink recordingSink = (event) -> this.events.add(event);

	@Test
	void disabledPlaneRejectsEveryOperation() {
		LettuceAdminClient client = new LettuceAdminClient(factory(), AdminSettings.disabled(), null,
				PrincipalProvider.unspecified(), KeyCodec.of("", ""));
		assertThatThrownBy(client::flushAll).isInstanceOf(AdminOperationDisabledException.class);
		assertThatThrownBy(client::dbSize).isInstanceOf(AdminOperationDisabledException.class);
		assertThatThrownBy(() -> client.scan(ScanRequest.builder().build()))
			.isInstanceOf(AdminOperationDisabledException.class);
		assertThat(this.invokedCommands).isEmpty();
	}

	@Test
	void enabledPlaneRequiresAnAuditSink() {
		assertThatThrownBy(() -> new LettuceAdminClient(factory(), AdminSettings.of(true), null,
				PrincipalProvider.unspecified(), KeyCodec.of("", "")))
			.isInstanceOf(EasyRedisConfigurationException.class)
			.hasMessageContaining("audit sink");
	}

	@Test
	void intentFailureForbidsTheOperation() {
		AuditEventSink failing = (event) -> {
			throw new IllegalStateException("siem down");
		};
		LettuceAdminClient client = new LettuceAdminClient(factory(), AdminSettings.of(true), failing,
				PrincipalProvider.unspecified(), KeyCodec.of("", ""));
		assertThatThrownBy(client::flushDb).isInstanceOf(AuditUnavailableException.class)
			.hasMessageContaining("forbidden");
		assertThat(this.invokedCommands).isEmpty();
	}

	@Test
	void successfulOperationRecordsIntentAndOutcomeWithPrincipal() {
		LettuceAdminClient client = new LettuceAdminClient(factory(), AdminSettings.of(true), this.recordingSink,
				() -> "deployer-7", KeyCodec.of("", ""));
		client.flushDb();
		assertThat(this.invokedCommands).containsExactly("flushdb");
		assertThat(this.events).hasSize(2);
		assertThat(this.events.get(0).getPhase()).isEqualTo(AuditEvent.Phase.INTENT);
		assertThat(this.events.get(0).getPrincipal()).isEqualTo("deployer-7");
		assertThat(this.events.get(1).getOutcome()).isEqualTo(AuditEvent.Outcome.SUCCESS);
		assertThat(this.events.get(1).getOperation()).isEqualTo("FLUSHDB");
	}

	@Test
	void configSetRedactsTheValueInAuditArguments() {
		LettuceAdminClient client = new LettuceAdminClient(factory(), AdminSettings.of(true), this.recordingSink,
				PrincipalProvider.unspecified(), KeyCodec.of("", ""));
		client.configSet("maxmemory", "2gb");
		assertThat(this.events.get(0).getMaskedArguments().get(0)).isEqualTo("maxmemory=<redacted>");
		assertThat(this.events.get(0).getMaskedArguments().get(0)).doesNotContain("2gb");
	}

	@Test
	void outcomeFailureIsMarkedUnknownForReconciliation() {
		List<AuditEvent> recorded = new ArrayList<>();
		AuditEventSink flaky = new AuditEventSink() {
			private int calls;

			@Override
			public void record(AuditEvent event) {
				this.calls++;
				if (this.calls == 2) {
					throw new IllegalStateException("siem down");
				}
				recorded.add(event);
			}
		};
		LettuceAdminClient client = new LettuceAdminClient(factory(), AdminSettings.of(true), flaky,
				PrincipalProvider.unspecified(), KeyCodec.of("", ""));
		client.flushAll();
		assertThat(recorded).hasSize(2);
		assertThat(recorded.get(1).getOutcome()).isEqualTo(AuditEvent.Outcome.UNKNOWN);
		assertThat(recorded.get(1).getDetail()).contains("outcome audit failed");
	}

	@Test
	void scanRequestValidatesItsBounds() {
		assertThatThrownBy(() -> ScanRequest.builder().count(0)).isInstanceOf(EasyRedisConfigurationException.class);
		assertThatThrownBy(() -> ScanRequest.builder().maxBatches(-1))
			.isInstanceOf(EasyRedisConfigurationException.class);
		assertThatThrownBy(() -> ScanRequest.builder().interBatchDelay(Duration.ofMillis(-1)))
			.isInstanceOf(EasyRedisConfigurationException.class);
		ScanRequest request = ScanRequest.builder().build();
		assertThat(request.getCount()).isEqualTo(ScanRequest.DEFAULT_COUNT);
		assertThat(request.getMaxBatches()).isEqualTo(ScanRequest.DEFAULT_MAX_BATCHES);
	}

	@Test
	void scanSessionYieldsKeysAndStopsWhenFinished() {
		LettuceAdminClient client = new LettuceAdminClient(factory(), AdminSettings.of(true), this.recordingSink,
				PrincipalProvider.unspecified(), KeyCodec.of("", ""));
		try (ScanSession session = client.scan(ScanRequest.builder().build())) {
			assertThat(session.hasNext()).isTrue();
			assertThat(session.next()).containsExactly(1);
			assertThat(session.next()).containsExactly(2);
			assertThat(session.hasNext()).isFalse();
		}
	}

	private EasyRedisConnectionFactory factory() {
		return new EasyRedisConnectionFactory() {
			@Override
			public String getInstanceName() {
				return "ops";
			}

			@Override
			public RedisMode getMode() {
				return RedisMode.STANDALONE;
			}

			@Override
			@SuppressWarnings("unchecked")
			public io.lettuce.core.api.StatefulConnection<byte[], byte[]> getConnection() {
				return (io.lettuce.core.api.StatefulConnection<byte[], byte[]>) Proxy.newProxyInstance(
						LettuceAdminClientTests.class.getClassLoader(),
						new Class<?>[] { StatefulRedisConnection.class }, connectionHandler());
			}

			@Override
			public io.lettuce.core.api.StatefulConnection<byte[], byte[]> getReadConnection() {
				throw new UnsupportedOperationException();
			}

			@Override
			public io.lettuce.core.pubsub.StatefulRedisPubSubConnection<byte[], byte[]> getPubSubConnection() {
				throw new UnsupportedOperationException();
			}

			@Override
			public BlockingCommandPool getBlockingCommandPool() {
				throw new UnsupportedOperationException();
			}

			@Override
			public BlockingCommandPool getPipelinePool() {
				throw new UnsupportedOperationException();
			}

			@Override
			public void validate() {
			}

			@Override
			public void close() {
			}
		};
	}

	private InvocationHandler connectionHandler() {
		return (proxy, method, args) -> {
			if ("sync".equals(method.getName())) {
				return Proxy.newProxyInstance(LettuceAdminClientTests.class.getClassLoader(),
						new Class<?>[] { RedisCommands.class }, commandsHandler());
			}
			throw new UnsupportedOperationException(method.getName());
		};
	}

	private InvocationHandler commandsHandler() {
		return (proxy, method, args) -> {
			this.invokedCommands.add(method.getName());
			switch (method.getName()) {
				case "flushdb":
				case "flushall":
					return "OK";
				case "dbsize":
					return 42L;
				case "configGet":
					return Collections.singletonMap("maxmemory", "2gb");
				case "configSet":
					return "OK";
				case "scan":
					io.lettuce.core.KeyScanCursor<byte[]> cursor = new io.lettuce.core.KeyScanCursor<byte[]>() {
						@Override
						public List<byte[]> getKeys() {
							return java.util.Arrays.asList(new byte[] { 1 }, new byte[] { 2 });
						}
					};
					cursor.setFinished(true);
					return cursor;
				default:
					throw new UnsupportedOperationException(method.getName());
			}
		};
	}

}

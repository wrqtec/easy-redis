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

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisKeyCommands;
import io.lettuce.core.api.sync.RedisServerCommands;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;

import io.github.easyredis.core.exception.AdminOperationDisabledException;
import io.github.easyredis.core.exception.AuditUnavailableException;
import io.github.easyredis.core.exception.DangerousOperationException;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.key.KeyMasker;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Lettuce-backed {@link EasyRedisAdminClient}. Management commands run on the instance
 * connection through the synchronous API — they are rare, operator-triggered calls; what
 * matters is that they are gated, audited and never reachable from the business Ops.
 *
 * <p>
 * When the plane is enabled an {@link AuditEventSink} is mandatory: without a working
 * sink the plane fails closed at construction time.
 *
 * @author Easy Redis contributors
 */
public final class LettuceAdminClient implements EasyRedisAdminClient {

	private final EasyRedisConnectionFactory factory;

	private final AdminSettings settings;

	private final AuditEventSink sink;

	private final PrincipalProvider principalProvider;

	private final KeyCodec keyCodec;

	private volatile boolean closed;

	/**
	 * Create the client.
	 * @param factory the instance connection factory
	 * @param settings the admin settings; the plane is disabled by default
	 * @param sink the audit sink; mandatory when the plane is enabled
	 * @param principalProvider the security SPI supplying the calling principal
	 * @param keyCodec the instance key codec; SCAN speaks logical keys like every other
	 * entry point — the match pattern is prefix-encoded and returned keys are decoded
	 */
	public LettuceAdminClient(EasyRedisConnectionFactory factory, AdminSettings settings, AuditEventSink sink,
			PrincipalProvider principalProvider, KeyCodec keyCodec) {
		if (factory == null || settings == null || principalProvider == null || keyCodec == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, null,
					"factory, settings, principal provider and key codec are required", null);
		}
		if (settings.isEnabled() && sink == null) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, null,
					"an audit sink is mandatory when the management plane is enabled; the plane fails closed", null);
		}
		this.factory = factory;
		this.settings = settings;
		this.sink = sink;
		this.principalProvider = principalProvider;
		this.keyCodec = keyCodec;
	}

	@Override
	public void flushDb() {
		auditedVoid("FLUSHDB", Collections.emptyList(), () -> serverCommands().flushdb());
	}

	@Override
	public void flushAll() {
		auditedVoid("FLUSHALL", Collections.emptyList(), () -> serverCommands().flushall());
	}

	@Override
	public Map<String, String> configGet(String pattern) {
		return audited("CONFIG-GET", Collections.singletonList(pattern), () -> serverCommands().configGet(pattern));
	}

	@Override
	public void configSet(String parameter, String value) {
		auditedVoid("CONFIG-SET", Collections.singletonList(parameter + "=<redacted>"),
				() -> serverCommands().configSet(parameter, value));
	}

	@Override
	public long dbSize() {
		return audited("DBSIZE", Collections.emptyList(), () -> serverCommands().dbsize());
	}

	@Override
	public ScanSession scan(ScanRequest request) {
		if (request == null) {
			throw new IllegalArgumentException("scan request must not be null");
		}
		checkEnabled("SCAN");
		String principal = this.principalProvider.currentPrincipal();
		List<String> args = Collections.singletonList(
				"match=" + (request.getMatchPattern() != null ? KeyMasker.mask(request.getMatchPattern()) : "*"));
		recordIntent(principal, "SCAN", args);
		RedisKeyCommands<byte[], byte[]> keys;
		try {
			keys = keyCommands();
		}
		catch (RuntimeException ex) {
			recordOutcomeBestEffort(principal, "SCAN", args, AuditEvent.Outcome.FAILED, ex.getMessage());
			throw ex;
		}
		// The session is lazy: iteration happens after this method returns, so the
		// OUTCOME is recorded when the session closes — never before the work happened.
		return new LettuceScanSession(request, keys, this.keyCodec,
				(outcome, detail) -> recordOutcomeBestEffort(principal, "SCAN", args, outcome, detail),
				this.factory.getInstanceName());
	}

	@Override
	public void close() {
		this.closed = true;
	}

	private void checkEnabled(String operation) {
		if (this.closed) {
			throw new IllegalStateException("admin client is closed");
		}
		if (!this.settings.isEnabled()) {
			throw new AdminOperationDisabledException(this.factory.getInstanceName(), operation);
		}
	}

	private <T> T audited(String operation, List<String> maskedArguments, Supplier<T> action) {
		checkEnabled(operation);
		String principal = this.principalProvider.currentPrincipal();
		recordIntent(principal, operation, maskedArguments);
		try {
			T result = action.get();
			recordOutcomeBestEffort(principal, operation, maskedArguments, AuditEvent.Outcome.SUCCESS, null);
			return result;
		}
		catch (RuntimeException ex) {
			recordOutcomeBestEffort(principal, operation, maskedArguments, AuditEvent.Outcome.FAILED, ex.getMessage());
			throw ex;
		}
	}

	private void auditedVoid(String operation, List<String> maskedArguments, Runnable action) {
		audited(operation, maskedArguments, () -> {
			action.run();
			return null;
		});
	}

	private void recordIntent(String principal, String operation, List<String> maskedArguments) {
		try {
			this.sink.record(AuditEvent.intent(principal, this.factory.getInstanceName(), operation, maskedArguments));
		}
		catch (Exception ex) {
			throw new AuditUnavailableException(this.factory.getInstanceName(),
					"audit INTENT for " + operation + " could not be persisted; the operation is forbidden", ex);
		}
	}

	private void recordOutcomeBestEffort(String principal, String operation, List<String> maskedArguments,
			AuditEvent.Outcome outcome, String detail) {
		try {
			this.sink.record(AuditEvent.outcome(principal, this.factory.getInstanceName(), operation, maskedArguments,
					outcome, detail));
		}
		catch (Exception ex) {
			// The executed management action is never pretended to be rolled back: keep
			// the INTENT, flag the result UNKNOWN for reconciliation, and only if that
			// marker cannot be persisted either does the call fail closed.
			try {
				this.sink.record(AuditEvent.outcome(principal, this.factory.getInstanceName(), operation,
						maskedArguments, AuditEvent.Outcome.UNKNOWN, "outcome audit failed: " + ex.getMessage()));
			}
			catch (Exception second) {
				throw new AuditUnavailableException(this.factory.getInstanceName(), "audit OUTCOME for " + operation
						+ " could not be persisted, not even as UNKNOWN; reconcile manually", second);
			}
		}
	}

	private RedisServerCommands<byte[], byte[]> serverCommands() {
		return syncApi();
	}

	private RedisKeyCommands<byte[], byte[]> keyCommands() {
		return syncApi();
	}

	@SuppressWarnings("unchecked")
	private <T> T syncApi() {
		io.lettuce.core.api.StatefulConnection<byte[], byte[]> connection = this.factory.getConnection();
		if (connection instanceof StatefulRedisClusterConnection) {
			return (T) ((StatefulRedisClusterConnection<byte[], byte[]>) connection).sync();
		}
		return (T) ((StatefulRedisConnection<byte[], byte[]>) connection).sync();
	}

	/**
	 * Bounded SCAN iteration over the Lettuce cursor. Speaks logical keys: the match
	 * pattern is encoded through the instance {@link KeyCodec} and returned keys are
	 * decoded back. The audit OUTCOME is recorded exactly once, at close.
	 */
	private static final class LettuceScanSession implements ScanSession {

		private final ScanRequest request;

		private final RedisKeyCommands<byte[], byte[]> commands;

		private final KeyCodec keyCodec;

		private final OutcomeRecorder outcomeRecorder;

		private final String instanceName;

		private ScanCursor cursor = ScanCursor.INITIAL;

		private Iterator<byte[]> batch = Collections.emptyIterator();

		private int batches;

		private boolean finished;

		private boolean closed;

		private String failure;

		LettuceScanSession(ScanRequest request, RedisKeyCommands<byte[], byte[]> commands, KeyCodec keyCodec,
				OutcomeRecorder outcomeRecorder, String instanceName) {
			this.request = request;
			this.commands = commands;
			this.keyCodec = keyCodec;
			this.outcomeRecorder = outcomeRecorder;
			this.instanceName = instanceName;
		}

		@Override
		public boolean hasNext() {
			if (this.closed) {
				return false;
			}
			while (!this.batch.hasNext() && !this.finished) {
				try {
					fetchNextBatch();
				}
				catch (RuntimeException ex) {
					this.failure = ex.getMessage();
					throw ex;
				}
			}
			return this.batch.hasNext();
		}

		@Override
		public byte[] next() {
			if (!hasNext()) {
				throw new NoSuchElementException("scan is exhausted");
			}
			return this.keyCodec.decode(this.batch.next()).getBytes(StandardCharsets.UTF_8);
		}

		private void fetchNextBatch() {
			if (this.batches >= this.request.getMaxBatches()) {
				throw new DangerousOperationException(this.instanceName, "scan exhausted its budget of "
						+ this.request.getMaxBatches() + " batches; narrow the match pattern or raise the budget");
			}
			throttle();
			ScanArgs args = ScanArgs.Builder.limit(this.request.getCount());
			if (this.request.getMatchPattern() != null) {
				String physicalPattern = new String(this.keyCodec.encodePattern(this.request.getMatchPattern()),
						StandardCharsets.UTF_8);
				args = ScanArgs.Builder.matches(physicalPattern).limit(this.request.getCount());
			}
			KeyScanCursor<byte[]> next = this.commands.scan(this.cursor, args);
			this.batches++;
			this.cursor = next;
			this.batch = next.getKeys().iterator();
			this.finished = next.isFinished();
		}

		private void throttle() {
			if (this.request.getInterBatchDelay().isZero()) {
				return;
			}
			try {
				Thread.sleep(this.request.getInterBatchDelay().toMillis());
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("scan interrupted", ex);
			}
		}

		@Override
		public void close() {
			if (this.closed) {
				return;
			}
			this.closed = true;
			this.batch = Collections.emptyIterator();
			if (this.failure != null) {
				this.outcomeRecorder.record(AuditEvent.Outcome.FAILED, this.failure);
			}
			else {
				this.outcomeRecorder.record(AuditEvent.Outcome.SUCCESS, null);
			}
		}

	}

	/**
	 * Records the deferred audit OUTCOME of a scan session.
	 */
	@FunctionalInterface
	private interface OutcomeRecorder {

		void record(AuditEvent.Outcome outcome, String detail);

	}

}

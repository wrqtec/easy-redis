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
package io.github.easyredis.idempotency;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.scope.EasyRedisWorkScope;

/** ScriptOps-backed atomic idempotency store. */
final class RedisIdempotencyStore implements IdempotencyStore {

	private static final String RECORD_SUFFIX = ":easyredis:idem:record";

	private static final String RESULT_SUFFIX = ":easyredis:idem:result";

	private final EasyRedisClient client;

	private final EasyRedisWorkScope scope;

	private final AtomicBoolean open = new AtomicBoolean(true);

	RedisIdempotencyStore(EasyRedisClient client) {
		this.client = client;
		this.scope = client.openScope();
		client.script().register(IdempotencyScripts.ACQUIRE);
		client.script().register(IdempotencyScripts.COMPLETE);
		client.script().register(IdempotencyScripts.RESULT);
		client.script().register(IdempotencyScripts.RELEASE);
		client.script().register(IdempotencyScripts.RECONCILE);
	}

	@Override
	public IdempotencyClaim acquire(IdempotencyRequest request) {
		if (request == null) {
			throw new IdempotencyUsageException("request must not be null");
		}
		requireOpen();
		List<String> keys = keys(request.getKey());
		List<Object> args = Arrays.<Object>asList("acquire", request.getOwnerToken(), request.getGeneration(),
				request.getFingerprint().getValue(), request.processingTimeoutMillis(),
				request.recordRetentionMillis());
		IdempotencyScripts.Reply reply = execute(IdempotencyScripts.ACQUIRE_SCRIPT, keys, args);
		if (reply.code() == IdempotencyScripts.Reply.CONFLICT) {
			throw new IdempotencyConflictException("idempotency key is already associated with another fingerprint");
		}
		if (reply.code() == IdempotencyScripts.Reply.INVALID) {
			throw new IdempotencyUsageException("processing lease or record retention exceeds Redis exact arithmetic");
		}
		requireCode(reply, IdempotencyScripts.Reply.ACQUIRED, IdempotencyScripts.Reply.PROCESSING,
				IdempotencyScripts.Reply.WITH_RESULT, IdempotencyScripts.Reply.WITHOUT_RESULT,
				IdempotencyScripts.Reply.UNKNOWN);
		return new IdempotencyClaim(reply.code() == IdempotencyScripts.Reply.ACQUIRED, reply.record(request.getKey()));
	}

	@Override
	public IdempotencyRecord complete(IdempotencyCompletion completion) {
		if (completion == null) {
			throw new IdempotencyUsageException("completion must not be null");
		}
		requireOpen();
		IdempotencyRequest request = completion.getRequest();
		String payload = completion.hasResult() ? Base64.getEncoder().encodeToString(completion.resultBytes()) : "-";
		List<Object> args = Arrays.<Object>asList(request.getOwnerToken(), request.getGeneration(),
				request.getFingerprint().getValue(), completion.hasResult() ? 1 : 0,
				completion.getSerializerId().orElse("-"), payload,
				completion.hasResult() ? completion.resultTtlMillis() : 0);
		IdempotencyScripts.Reply reply = execute(IdempotencyScripts.COMPLETE_SCRIPT, keys(request.getKey()), args);
		if (reply.code() == IdempotencyScripts.Reply.MISSING) {
			throw new IdempotencyCompletionException(
					"processing record no longer exists; reconcile the business outcome");
		}
		if (reply.code() == IdempotencyScripts.Reply.CONFLICT) {
			throw new IdempotencyCompletionException(
					"processing record owner, generation, fingerprint or state no longer matches");
		}
		if (reply.code() == IdempotencyScripts.Reply.INVALID) {
			throw new IdempotencyUsageException("result TTL exceeds Redis exact arithmetic bounds");
		}
		requireCode(reply, IdempotencyScripts.Reply.WITH_RESULT, IdempotencyScripts.Reply.WITHOUT_RESULT);
		return reply.record(request.getKey());
	}

	@Override
	public Optional<IdempotencyRecord> find(String key) {
		if (key == null || key.trim().isEmpty()) {
			throw new IdempotencyUsageException("key must not be blank");
		}
		requireOpen();
		List<Object> args = Arrays.<Object>asList("inspect", "-", 0,
				"0000000000000000000000000000000000000000000000000000000000000000", 1, 1);
		IdempotencyScripts.Reply reply = execute(IdempotencyScripts.ACQUIRE_SCRIPT, keys(key), args);
		if (reply.code() == IdempotencyScripts.Reply.EMPTY) {
			return Optional.empty();
		}
		requireCode(reply, IdempotencyScripts.Reply.PROCESSING, IdempotencyScripts.Reply.WITH_RESULT,
				IdempotencyScripts.Reply.WITHOUT_RESULT, IdempotencyScripts.Reply.UNKNOWN);
		return Optional.of(reply.record(key));
	}

	@Override
	public Optional<IdempotencyResult> findResult(String key) {
		if (key == null || key.trim().isEmpty()) {
			throw new IdempotencyUsageException("key must not be blank");
		}
		requireOpen();
		String raw = executeRaw(IdempotencyScripts.RESULT_SCRIPT, keys(key), Collections.emptyList());
		IdempotencyScripts.ResultReply reply = IdempotencyScripts.ResultReply.parse(raw);
		if (reply.code() != 3) {
			return Optional.empty();
		}
		try {
			return Optional
				.of(new IdempotencyResult(reply.serializerId(), Base64.getDecoder().decode(reply.payload())));
		}
		catch (IllegalArgumentException ex) {
			throw new EasyRedisIdempotencyException(IdempotencyErrorCode.RESULT_INVALID,
					"stored idempotency result is not valid Base64", ex);
		}
	}

	@Override
	public boolean release(IdempotencyRequest request) {
		if (request == null) {
			throw new IdempotencyUsageException("request must not be null");
		}
		requireOpen();
		List<Object> args = Arrays.<Object>asList(request.getOwnerToken(), request.getGeneration(),
				request.getFingerprint().getValue());
		String raw = executeRaw(IdempotencyScripts.RELEASE_SCRIPT, keys(request.getKey()), args);
		if ("1".equals(raw)) {
			return true;
		}
		if ("0".equals(raw)) {
			return false;
		}
		throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
				"idempotency release script returned unsupported reply");
	}

	@Override
	public boolean reconcileSuccess(IdempotencyRecord expected) {
		return reconcile("success", expected);
	}

	@Override
	public boolean discardUnknown(IdempotencyRecord expected) {
		return reconcile("discard", expected);
	}

	private boolean reconcile(String action, IdempotencyRecord expected) {
		if (expected == null) {
			throw new IdempotencyUsageException("expected reconciliation record must not be null");
		}
		requireOpen();
		List<Object> args = Arrays.<Object>asList(action, expected.getOwnerToken(), expected.getGeneration(),
				expected.getFingerprint().getValue());
		String raw = executeRaw(IdempotencyScripts.RECONCILE_SCRIPT, keys(expected.getKey()), args);
		if ("1".equals(raw)) {
			return true;
		}
		if ("0".equals(raw)) {
			return false;
		}
		throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
				"idempotency reconciliation script returned unsupported reply");
	}

	private IdempotencyScripts.Reply execute(String script, List<String> keys, List<Object> args) {
		return IdempotencyScripts.Reply.parse(executeRaw(script, keys, args));
	}

	private String executeRaw(String script, List<String> keys, List<Object> args) {
		try {
			byte[] reply = this.scope.capture().call(() -> this.client.script().executeRaw(script, keys, args));
			return (reply != null) ? new String(reply, StandardCharsets.UTF_8) : null;
		}
		catch (RuntimeException ex) {
			throw ex;
		}
		catch (Exception ex) {
			throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
					"unexpected checked idempotency script failure", ex);
		}
	}

	private static List<String> keys(String key) {
		// Appending after the logical key preserves an existing {...} hash tag.
		return Arrays.asList(key + RECORD_SUFFIX, key + RESULT_SUFFIX);
	}

	private void requireOpen() {
		if (!this.open.get()) {
			throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STORE_CLOSED, "idempotency store is closed");
		}
	}

	private static void requireCode(IdempotencyScripts.Reply reply, int... expected) {
		for (int code : expected) {
			if (reply.code() == code) {
				return;
			}
		}
		throw new EasyRedisIdempotencyException(IdempotencyErrorCode.STATE_SCRIPT,
				"idempotency script returned unexpected status " + reply.code());
	}

	@Override
	public String getInstanceName() {
		return this.client.getInstanceName();
	}

	@Override
	public void close() {
		if (this.open.compareAndSet(true, false)) {
			this.scope.close();
		}
	}

}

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

import java.time.Duration;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyExecutorTests {

	private static final IdempotencyFingerprint FINGERPRINT = IdempotencyFingerprint
		.of("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");

	@Test
	void commitTransitionsToSuccessWithoutResult() throws Exception {
		FakeStore store = new FakeStore(true);
		IdempotencyExecution<Integer> execution = new IdempotencyExecutor(store).execute(request(),
				IdempotencyTransactions.direct(), () -> 42);
		assertThat(execution.isExecuted()).isTrue();
		assertThat(execution.getBusinessResult()).contains(42);
		assertThat(execution.getRecord().getState()).isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
		assertThat(store.completions.get()).isEqualTo(1);
	}

	@Test
	void rollbackDoesNotWriteSuccess() {
		FakeStore store = new FakeStore(true);
		Exception business = new Exception("business");
		assertThatThrownBy(
				() -> new IdempotencyExecutor(store).execute(request(), IdempotencyTransactions.direct(), () -> {
					throw business;
				}))
			.isSameAs(business);
		assertThat(store.completions.get()).isZero();
	}

	@Test
	void afterCommitFailureIsUnknownAndNeverReplaysBusiness() {
		FakeStore store = new FakeStore(true);
		store.completionFailure = new IdempotencyCompletionException("storage unavailable");
		AtomicInteger calls = new AtomicInteger();
		IdempotencyRequest request = request();
		assertThatThrownBy(
				() -> new IdempotencyExecutor(store).execute(request, IdempotencyTransactions.direct(), () -> {
					calls.incrementAndGet();
					return "committed";
				}))
			.isInstanceOfSatisfying(IdempotencyUnknownException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(IdempotencyErrorCode.COMMIT_UNKNOWN);
				assertThat(ex.getKey()).isEqualTo(request.getKey());
				assertThat(ex.getCause()).isSameAs(store.completionFailure);
			});
		assertThat(calls.get()).isEqualTo(1);
	}

	@Test
	void existingStateNeverExecutesBusiness() throws Exception {
		FakeStore store = new FakeStore(false);
		IdempotencyExecution<String> execution = new IdempotencyExecutor(store).execute(request(),
				IdempotencyTransactions.direct(), () -> {
					throw new AssertionError("must not execute");
				});
		assertThat(execution.isExecuted()).isFalse();
		assertThat(execution.getBusinessResult()).isEmpty();
		assertThat(execution.getRecord().getState()).isEqualTo(IdempotencyState.PROCESSING);
	}

	@Test
	void outerTransactionReturnsProcessingSnapshotAndCompletesAfterCommit() throws Exception {
		FakeStore store = new FakeStore(true);
		AtomicInteger calls = new AtomicInteger();
		AtomicReference<Runnable> afterCommit = new AtomicReference<>();
		IdempotencyTransactionOperations deferred = new IdempotencyTransactionOperations() {
			@Override
			public <T> T execute(IdempotencyTransactionCallback<T> callback) throws Exception {
				return callback.doInTransaction(afterCommit::set);
			}

			@Override
			public boolean isAfterCommitPending() {
				return true;
			}
		};

		IdempotencyExecution<String> execution = new IdempotencyExecutor(store).execute(request(), deferred, () -> {
			calls.incrementAndGet();
			return "business-result";
		});

		assertThat(execution.isExecuted()).isTrue();
		assertThat(execution.getBusinessResult()).contains("business-result");
		assertThat(execution.getRecord().getState()).isEqualTo(IdempotencyState.PROCESSING);
		assertThat(store.completions).hasValue(0);
		assertThat(afterCommit.get()).isNotNull();
		afterCommit.get().run();
		assertThat(store.completions).hasValue(1);
		assertThat(calls).hasValue(1);
	}

	@Test
	void missingAfterCommitCallbackFailsClosedAsUnknown() {
		FakeStore store = new FakeStore(true);
		IdempotencyTransactionOperations brokenAdapter = new IdempotencyTransactionOperations() {
			@Override
			public <T> T execute(IdempotencyTransactionCallback<T> callback) throws Exception {
				return callback.doInTransaction(runnable -> {
				});
			}
		};
		assertThatThrownBy(() -> new IdempotencyExecutor(store).execute(request(), brokenAdapter, () -> "value"))
			.isInstanceOf(IdempotencyUnknownException.class)
			.hasMessageContaining("without confirming");
		assertThat(store.completions.get()).isZero();
	}

	@Test
	void skippedTransactionCallbackCannotFailOpenAsPending() {
		FakeStore store = new FakeStore(true);
		AtomicInteger businessCalls = new AtomicInteger();
		IdempotencyTransactionOperations brokenAdapter = new IdempotencyTransactionOperations() {
			@Override
			public <T> T execute(IdempotencyTransactionCallback<T> callback) {
				return null;
			}

			@Override
			public boolean isAfterCommitPending() {
				return true;
			}
		};

		assertThatThrownBy(() -> new IdempotencyExecutor(store).execute(request(), brokenAdapter, () -> {
			businessCalls.incrementAndGet();
			return "must-not-run";
		})).isInstanceOf(IdempotencyUnknownException.class).hasMessageContaining("without confirming");
		assertThat(businessCalls).hasValue(0);
		assertThat(store.completions).hasValue(0);
	}

	@Test
	void resultCompletionIsCreatedAfterBusinessReturns() throws Exception {
		FakeStore store = new FakeStore(true);
		IdempotencyRequest request = request();
		IdempotencyExecution<String> execution = new IdempotencyExecutor(store).execute(request,
				IdempotencyTransactions.direct(), () -> "value", (ignoredRequest, result) -> IdempotencyCompletion
					.withResult(request, result.getBytes(StandardCharsets.UTF_8), "string", Duration.ofSeconds(1)));
		assertThat(execution.getRecord().getState()).isEqualTo(IdempotencyState.SUCCESS_WITH_RESULT);
		assertThat(store.lastCompletion.hasResult()).isTrue();
		assertThat(store.lastCompletion.resultBytes()).isEqualTo("value".getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void serializationFailureAfterCommitIsUnknown() {
		FakeStore store = new FakeStore(true);
		RuntimeException serialization = new IllegalStateException("cannot serialize");
		AtomicInteger calls = new AtomicInteger();
		assertThatThrownBy(
				() -> new IdempotencyExecutor(store).execute(request(), IdempotencyTransactions.direct(), () -> {
					calls.incrementAndGet();
					return "value";
				}, (request, result) -> {
					throw serialization;
				}))
			.isInstanceOfSatisfying(IdempotencyUnknownException.class,
					ex -> assertThat(ex.getCause()).isSameAs(serialization));
		assertThat(calls.get()).isEqualTo(1);
		assertThat(store.completions.get()).isZero();
	}

	static IdempotencyRequest request() {
		return IdempotencyRequest.newRequest("order:1", FINGERPRINT, Duration.ofSeconds(1), Duration.ofSeconds(2));
	}

	static final class FakeStore implements IdempotencyStore {

		private final boolean acquired;

		private final AtomicInteger completions = new AtomicInteger();

		private RuntimeException completionFailure;

		private IdempotencyCompletion lastCompletion;

		private FakeStore(boolean acquired) {
			this.acquired = acquired;
		}

		@Override
		public IdempotencyClaim acquire(IdempotencyRequest request) {
			return new IdempotencyClaim(this.acquired, record(request, IdempotencyState.PROCESSING));
		}

		@Override
		public IdempotencyRecord complete(IdempotencyCompletion completion) {
			this.completions.incrementAndGet();
			this.lastCompletion = completion;
			if (this.completionFailure != null) {
				throw this.completionFailure;
			}
			return record(completion.getRequest(), completion.hasResult() ? IdempotencyState.SUCCESS_WITH_RESULT
					: IdempotencyState.SUCCESS_WITHOUT_RESULT);
		}

		@Override
		public Optional<IdempotencyResult> findResult(String key) {
			return Optional.empty();
		}

		@Override
		public boolean release(IdempotencyRequest request) {
			return false;
		}

		@Override
		public Optional<IdempotencyRecord> find(String key) {
			return Optional.empty();
		}

		@Override
		public boolean reconcileSuccess(IdempotencyRecord expected) {
			return false;
		}

		@Override
		public boolean discardUnknown(IdempotencyRecord expected) {
			return false;
		}

		@Override
		public String getInstanceName() {
			return "fake";
		}

		@Override
		public void close() {
		}

		private static IdempotencyRecord record(IdempotencyRequest request, IdempotencyState state) {
			return new IdempotencyRecord(request.getKey(), state, request.getOwnerToken(), request.getGeneration(),
					request.getFingerprint(), Instant.now().plusMillis(1000), Instant.now());
		}

	}

}

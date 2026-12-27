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
package io.github.easyredis.core.retry;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.ConnectionAcquisitionException;
import io.github.easyredis.core.exception.DisconnectedException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.QueueFullException;
import io.github.easyredis.core.exception.RedisCommandTimeoutException;
import io.github.easyredis.core.exception.RedisConnectionException;
import io.github.easyredis.core.exception.ResultUnknownException;
import io.github.easyredis.core.retry.RetryMatrix.CommandCategory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link RetrySettings}, {@link RetryMatrix}, {@link FailureClassifier}
 * and {@link RetryExecutor}.
 *
 * @author Easy Redis contributors
 */
class RetryTests {

	@Test
	void defaultSettingsNeverRetry() {
		RetrySettings settings = RetrySettings.defaults();
		assertThat(settings.getMaxAttempts()).isEqualTo(1);
		assertThat(settings.isRetryEnabled()).isFalse();
	}

	@Test
	void settingsValidateRanges() {
		assertThatThrownBy(() -> RetrySettings.builder().maxAttempts(0).build())
			.isInstanceOf(EasyRedisConfigurationException.class);
		assertThatThrownBy(() -> RetrySettings.builder().totalDeadline(Duration.ZERO).build())
			.isInstanceOf(EasyRedisConfigurationException.class);
		assertThatThrownBy(() -> RetrySettings.builder().initialBackoff(Duration.ofSeconds(5)).build())
			.isInstanceOf(EasyRedisConfigurationException.class)
			.hasMessageContaining("max-backoff");
		assertThatThrownBy(() -> RetrySettings.builder().backoffMultiplier(0.5d).build())
			.isInstanceOf(EasyRedisConfigurationException.class);
	}

	@Test
	void classifierMarksPreDispatchFailuresAsBeforeSend() {
		assertThat(FailureClassifier.classify(new QueueFullException("primary", "full")))
			.isEqualTo(FailureClassification.FAILED_BEFORE_SEND);
		assertThat(FailureClassifier.classify(new DisconnectedException("primary", "down")))
			.isEqualTo(FailureClassification.FAILED_BEFORE_SEND);
		assertThat(FailureClassifier
			.classify(new ConnectionAcquisitionException("primary", "failed to acquire connection", null)))
			.isEqualTo(FailureClassification.FAILED_BEFORE_SEND);
	}

	@Test
	void classifierMarksDispatchedFailuresAsUnknown() {
		assertThat(FailureClassifier.classify(new RedisCommandTimeoutException("primary", "timed out", null)))
			.isEqualTo(FailureClassification.RESULT_UNKNOWN);
		assertThat(FailureClassifier.classify(new RedisConnectionException(EasyRedisErrorCode.CONNECTION_FAILED,
				"primary", "connection reset mid-flight", null)))
			.isEqualTo(FailureClassification.RESULT_UNKNOWN);
		assertThat(FailureClassifier.classify(new IllegalStateException("boom")))
			.isEqualTo(FailureClassification.RESULT_UNKNOWN);
	}

	@Test
	void matrixNeverRetriesConditionalScriptsPipelinesOrSplits() {
		RetrySettings retrying = RetrySettings.builder().maxAttempts(3).build();
		assertThat(RetryMatrix.mayRetry(CommandCategory.NX_OR_TTL_WRITE, retrying,
				FailureClassification.FAILED_BEFORE_SEND, false))
			.isFalse();
		assertThat(RetryMatrix.mayRetry(CommandCategory.LUA, retrying, FailureClassification.FAILED_BEFORE_SEND, false))
			.isFalse();
		assertThat(RetryMatrix.mayRetry(CommandCategory.PIPELINE, retrying, FailureClassification.FAILED_BEFORE_SEND,
				false))
			.isFalse();
		assertThat(RetryMatrix.mayRetry(CommandCategory.MULTI_KEY_SPLIT, retrying,
				FailureClassification.FAILED_BEFORE_SEND, false))
			.isFalse();
	}

	@Test
	void matrixRequiresDedupeRecordForDedupWrites() {
		RetrySettings retrying = RetrySettings.builder().maxAttempts(3).build();
		assertThat(RetryMatrix.mayRetry(CommandCategory.DEDUP_WRITE, retrying, FailureClassification.FAILED_BEFORE_SEND,
				false))
			.isFalse();
		assertThat(RetryMatrix.mayRetry(CommandCategory.DEDUP_WRITE, retrying, FailureClassification.FAILED_BEFORE_SEND,
				true))
			.isTrue();
	}

	@Test
	void matrixRequiresOptInAndNeverRetriesUnknownResults() {
		RetrySettings retrying = RetrySettings.builder().maxAttempts(3).build();
		assertThat(RetryMatrix.mayRetry(CommandCategory.PLAIN_READ, RetrySettings.defaults(),
				FailureClassification.FAILED_BEFORE_SEND, false))
			.isFalse();
		assertThat(
				RetryMatrix.mayRetry(CommandCategory.PLAIN_READ, retrying, FailureClassification.RESULT_UNKNOWN, false))
			.isFalse();
		assertThat(RetryMatrix.mayRetry(CommandCategory.PLAIN_WRITE, retrying, FailureClassification.RESULT_UNKNOWN,
				false))
			.isFalse();
	}

	@Test
	void executorRetriesBeforeSendFailuresWithinAttemptBudget() {
		RetryExecutor executor = new RetryExecutor("primary");
		AtomicInteger attempts = new AtomicInteger();
		RetrySettings settings = RetrySettings.builder()
			.maxAttempts(3)
			.initialBackoff(Duration.ofMillis(1))
			.maxBackoff(Duration.ofMillis(2))
			.build();
		String result = executor.execute("get", CommandCategory.PLAIN_READ, settings, () -> {
			if (attempts.incrementAndGet() < 3) {
				throw new QueueFullException("primary", "saturated");
			}
			return "value";
		});
		assertThat(result).isEqualTo("value");
		assertThat(attempts).hasValue(3);
	}

	@Test
	void executorNeverReplaysUnknownResults() {
		RetryExecutor executor = new RetryExecutor("primary");
		AtomicInteger attempts = new AtomicInteger();
		RetrySettings settings = RetrySettings.builder()
			.maxAttempts(5)
			.initialBackoff(Duration.ofMillis(1))
			.maxBackoff(Duration.ofMillis(2))
			.build();
		assertThatThrownBy(() -> executor.execute("set", CommandCategory.PLAIN_WRITE, settings, () -> {
			attempts.incrementAndGet();
			throw new RedisCommandTimeoutException("primary", "timed out", null);
		})).isInstanceOf(ResultUnknownException.class).hasMessageContaining("not replayed");
		assertThat(attempts).hasValue(1);
	}

	@Test
	void executorStopsAtSharedDeadline() {
		RetryExecutor executor = new RetryExecutor("primary");
		AtomicInteger attempts = new AtomicInteger();
		RetrySettings settings = RetrySettings.builder()
			.maxAttempts(1000)
			.totalDeadline(Duration.ofMillis(60))
			.initialBackoff(Duration.ofMillis(10))
			.maxBackoff(Duration.ofMillis(50))
			.build();
		long started = System.nanoTime();
		assertThatThrownBy(() -> executor.execute("get", CommandCategory.PLAIN_READ, settings, () -> {
			attempts.incrementAndGet();
			throw new DisconnectedException("primary", "down");
		})).isInstanceOf(DisconnectedException.class);
		long elapsedMillis = (System.nanoTime() - started) / 1_000_000L;
		assertThat(attempts.get()).isLessThan(1000);
		assertThat(elapsedMillis).isLessThan(1000);
	}

	@Test
	void executorDefaultFastPathReturnsBeforeSendFailureUnchanged() {
		RetryExecutor executor = new RetryExecutor("primary");
		AtomicInteger attempts = new AtomicInteger();
		QueueFullException failure = new QueueFullException("primary", "saturated");
		assertThatThrownBy(() -> executor.execute("get", CommandCategory.PLAIN_READ, RetrySettings.defaults(), () -> {
			attempts.incrementAndGet();
			throw failure;
		})).isSameAs(failure);
		assertThat(attempts).hasValue(1);
	}

	@Test
	void executorDefaultFastPathClassifiesUnknownWithoutReplay() {
		RetryExecutor executor = new RetryExecutor("primary");
		AtomicInteger attempts = new AtomicInteger();
		RedisCommandTimeoutException failure = new RedisCommandTimeoutException("primary", "timed out", null);
		assertThatThrownBy(() -> executor.execute("set", CommandCategory.PLAIN_WRITE, RetrySettings.defaults(), () -> {
			attempts.incrementAndGet();
			throw failure;
		})).isInstanceOf(ResultUnknownException.class).hasCause(failure).hasMessageContaining("not replayed");
		assertThat(attempts).hasValue(1);
	}

	@Test
	void executorDefaultFastPathDoesNotDoubleWrapUnknownResult() {
		RetryExecutor executor = new RetryExecutor("primary");
		AtomicInteger attempts = new AtomicInteger();
		ResultUnknownException failure = new ResultUnknownException("primary", "unknown", null);
		assertThatThrownBy(() -> executor.execute("set", CommandCategory.PLAIN_WRITE, RetrySettings.defaults(), () -> {
			attempts.incrementAndGet();
			throw failure;
		})).isSameAs(failure);
		assertThat(attempts).hasValue(1);
	}

	@Test
	void executorRunsOnceByDefault() {
		RetryExecutor executor = new RetryExecutor("primary");
		AtomicInteger attempts = new AtomicInteger();
		String result = executor.execute("get", CommandCategory.PLAIN_READ, RetrySettings.defaults(),
				() -> "once-" + attempts.incrementAndGet());
		assertThat(result).isEqualTo("once-1");
	}

}

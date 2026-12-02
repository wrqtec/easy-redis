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
import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyRequestTests {

	private static final IdempotencyFingerprint FINGERPRINT = IdempotencyFingerprint
		.of("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");

	@Test
	void newRequestGeneratesOwnerAndFirstGeneration() {
		IdempotencyRequest first = request(Duration.ofSeconds(2), Duration.ofMinutes(1));
		IdempotencyRequest second = request(Duration.ofSeconds(2), Duration.ofMinutes(1));
		assertThat(first.getOwnerToken()).isNotBlank().isNotEqualTo(second.getOwnerToken());
		assertThat(first.getGeneration()).isEqualTo(1);
		assertThat(first.getProcessingTimeout()).isEqualTo(Duration.ofSeconds(2));
		assertThat(first.getRecordRetention()).isEqualTo(Duration.ofMinutes(1));
	}

	@Test
	void processingLeaseAndRetentionCannotBeMixed() {
		assertThatThrownBy(() -> request(Duration.ofSeconds(2), Duration.ofMillis(1999)))
			.isInstanceOf(IdempotencyUsageException.class)
			.hasMessageContaining("recordRetention");
		assertThatThrownBy(() -> request(Duration.ZERO, Duration.ofSeconds(1)))
			.isInstanceOf(IdempotencyUsageException.class);
		assertThatThrownBy(() -> request(Duration.ofSeconds(1), Duration.ZERO))
			.isInstanceOf(IdempotencyUsageException.class);
	}

	@Test
	void ownerAndGenerationAreValidated() {
		assertThatThrownBy(() -> IdempotencyRequest.builder("key", FINGERPRINT)
			.ownerToken("owner with spaces")
			.processingTimeout(Duration.ofSeconds(1))
			.recordRetention(Duration.ofSeconds(2))
			.build()).isInstanceOf(IdempotencyUsageException.class);
		assertThatThrownBy(() -> IdempotencyRequest.builder("key", FINGERPRINT)
			.ownerToken("owner")
			.generation(0)
			.processingTimeout(Duration.ofSeconds(1))
			.recordRetention(Duration.ofSeconds(2))
			.build()).isInstanceOf(IdempotencyUsageException.class);
	}

	@Test
	void resultTtlIsIndependentAndPayloadIsDefensivelyCopied() {
		IdempotencyRequest request = request(Duration.ofSeconds(1), Duration.ofMinutes(1));
		byte[] result = "result".getBytes(StandardCharsets.UTF_8);
		IdempotencyCompletion completion = IdempotencyCompletion.withResult(request, result, "json",
				Duration.ofSeconds(3));
		result[0] = 0;
		assertThat(completion.getResult().get()).isEqualTo("result".getBytes(StandardCharsets.UTF_8));
		byte[] exposed = completion.getResult().get();
		exposed[0] = 0;
		assertThat(completion.getResult().get()).isEqualTo("result".getBytes(StandardCharsets.UTF_8));
		assertThat(completion.getResultTtl()).contains(Duration.ofSeconds(3));
		assertThat(request.getRecordRetention()).isEqualTo(Duration.ofMinutes(1));
		assertThatThrownBy(() -> IdempotencyCompletion.withResult(request, new byte[0], "json", null))
			.isInstanceOf(IdempotencyUsageException.class);
	}

	private static IdempotencyRequest request(Duration processing, Duration retention) {
		return IdempotencyRequest.newRequest("key", FINGERPRINT, processing, retention);
	}

}

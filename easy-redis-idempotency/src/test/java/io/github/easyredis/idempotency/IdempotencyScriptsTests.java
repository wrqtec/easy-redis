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

import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyScriptsTests {

	private static final String FINGERPRINT = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

	@Test
	void parsesProcessingRecord() {
		IdempotencyScripts.Reply reply = IdempotencyScripts.Reply
			.parse("1 PROCESSING owner-1 2 " + FINGERPRINT + " 1234 1200");
		IdempotencyRecord record = reply.record("key");
		assertThat(reply.code()).isEqualTo(IdempotencyScripts.Reply.PROCESSING);
		assertThat(record.getState()).isEqualTo(IdempotencyState.PROCESSING);
		assertThat(record.getOwnerToken()).isEqualTo("owner-1");
		assertThat(record.getGeneration()).isEqualTo(2);
		assertThat(record.getProcessingUntil()).contains(Instant.ofEpochMilli(1234));
		assertThat(record.getUpdatedAt()).isEqualTo(Instant.ofEpochMilli(1200));
	}

	@Test
	void successClearsProcessingDeadline() {
		IdempotencyRecord record = IdempotencyScripts.Reply
			.parse("3 SUCCESS_WITHOUT_RESULT owner-1 1 " + FINGERPRINT + " 0 1300")
			.record("key");
		assertThat(record.getState()).isEqualTo(IdempotencyState.SUCCESS_WITHOUT_RESULT);
		assertThat(record.getProcessingUntil()).isEmpty();
	}

	@Test
	void malformedRepliesNeverBecomeSuccessfulRecords() {
		assertThatThrownBy(() -> IdempotencyScripts.Reply.parse(null))
			.isInstanceOf(EasyRedisIdempotencyException.class);
		assertThatThrownBy(() -> IdempotencyScripts.Reply.parse("1 PROCESSING owner bad"))
			.isInstanceOf(EasyRedisIdempotencyException.class);
		assertThatThrownBy(() -> IdempotencyScripts.Reply.parse("1 PROCESSING owner nope " + FINGERPRINT + " 1 1"))
			.isInstanceOf(EasyRedisIdempotencyException.class);
		assertThatThrownBy(
				() -> IdempotencyScripts.Reply.parse("1 MADE_UP owner 1 " + FINGERPRINT + " 1 1").record("key"))
			.isInstanceOf(EasyRedisIdempotencyException.class);
	}

}

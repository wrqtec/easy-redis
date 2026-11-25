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
package io.github.easyredis.core.exception;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.exception.PartialMultiKeyException.KeyOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for the exception and result-unknown model (ER-103): stable codes in
 * messages, preserved causes, immutable partial outcomes, and no credential or
 * key-content leakage.
 */
class ExceptionModelTests {

	@Test
	void messageCarriesCodeAndInstance() {
		EasyRedisException ex = new EasyRedisException(EasyRedisErrorCode.CFG_NO_NODES, "orders", "no nodes", null);
		assertThat(ex.getMessage()).contains("[ER-CFG-003]").contains("[instance=orders]").contains("no nodes");
	}

	@Test
	void causeIsPreserved() {
		RuntimeException cause = new RuntimeException("boom");
		EasyRedisException ex = new EasyRedisException(EasyRedisErrorCode.CONNECTION_FAILED, "connect failed", cause);
		assertThat(ex.getCause()).isSameAs(cause);
	}

	@Test
	void crossSlotExposesSlotsButNotKeyMaterial() {
		CrossSlotException ex = new CrossSlotException("orders", Arrays.asList(1, 42, 3999), 3);
		assertThat(ex.getSlots()).containsExactlyInAnyOrder(1, 42, 3999);
		assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CROSS_SLOT);
		assertThatThrownBy(() -> ex.getSlots().add(7)).isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void partialMultiKeyOutcomesAreImmutableAndClassified() {
		Map<String, KeyOutcome> outcomes = new HashMap<>();
		outcomes.put("k1", KeyOutcome.SUCCESS);
		outcomes.put("k2", KeyOutcome.NOT_SENT);
		outcomes.put("k3", KeyOutcome.UNKNOWN);
		PartialMultiKeyException ex = new PartialMultiKeyException("orders", outcomes, null);
		assertThat(ex.getOutcomes()).containsEntry("k3", KeyOutcome.UNKNOWN);
		assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.PARTIAL_SUCCESS);
		assertThatThrownBy(() -> ex.getOutcomes().put("k4", KeyOutcome.SUCCESS))
			.isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void queueFullAndBackpressureCarryStableCodes() {
		assertThat(new QueueFullException("orders", "in-flight budget exhausted").getErrorCode())
			.isEqualTo(EasyRedisErrorCode.BACKPRESSURE_QUEUE_FULL);
		assertThat(new DisconnectedException("orders", "connection down").getErrorCode())
			.isEqualTo(EasyRedisErrorCode.CONNECTION_DISCONNECTED);
	}

	@Test
	void credentialsToStringNeverRevealsPassword() {
		Credentials credentials = Credentials.of("app", new char[] { 's', 'e', 'c', 'r', 'e', 't' });
		assertThat(credentials.toString()).doesNotContain("secret").contains("******");
		assertThat(Credentials.NONE.toString()).doesNotContain("******");
	}

	@Test
	void credentialsAreDefensivelyCopiedAndWipeable() {
		char[] password = { 'p', 'w' };
		Credentials credentials = Credentials.of(null, password);
		password[0] = 'X';
		char[] copy = credentials.getPassword();
		assertThat(copy).containsExactly('p', 'w');
		copy[0] = 'Y';
		assertThat(credentials.getPassword()).containsExactly('p', 'w');
		credentials.wipe();
		assertThat(credentials.getPassword()).containsExactly('\0', '\0');
	}

}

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
package io.github.easyredis.lock;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.EasyRedisErrorCode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * API surface tests (ER-200/201 public contract): options and settings validation, error
 * codes, and exception payloads. These pin the surface that ER-204 will wrap.
 */
class LockApiTests {

	@Test
	void factoryValidatesArguments() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		assertThatThrownBy(() -> EasyRedisLocks.create(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> EasyRedisLocks.create(stub.client(), null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> EasyRedisLocks.create(stub.client(), LockSettings.defaults(), null))
			.isInstanceOf(IllegalArgumentException.class);
		EasyRedisLock lock = EasyRedisLocks.create(stub.client());
		lock.close();
	}

	@Test
	void optionsEncodeLeaseModeAndFencing() {
		assertThat(LockOptions.defaults().getLeaseTime()).isNull();
		assertThat(LockOptions.defaults().isFencingEnabled()).isFalse();
		assertThat(LockOptions.fencing().isFencingEnabled()).isTrue();
		assertThat(LockOptions.fencing().getLeaseTime()).isNull();
		LockOptions fixed = LockOptions.fixedLease(Duration.ofSeconds(5));
		assertThat(fixed.getLeaseTime()).isEqualTo(Duration.ofSeconds(5));
		assertThat(fixed.isFencingEnabled()).isFalse();
		LockOptions both = fixed.withFencing();
		assertThat(both.getLeaseTime()).isEqualTo(Duration.ofSeconds(5));
		assertThat(both.isFencingEnabled()).isTrue();
		assertThat(LockOptions.defaults().withLeaseTime(Duration.ofSeconds(3)).getLeaseTime())
			.isEqualTo(Duration.ofSeconds(3));
		assertThatThrownBy(() -> LockOptions.fixedLease(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> LockOptions.fixedLease(Duration.ofSeconds(-1)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> LockOptions.fixedLease(null)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void settingsValidateAndDefaultPerDesign() {
		LockSettings defaults = LockSettings.defaults();
		assertThat(defaults.getLeaseTime()).isEqualTo(Duration.ofSeconds(30));
		assertThat(defaults.getRenewalInterval()).isEqualTo(Duration.ofSeconds(10));
		assertThat(defaults.getMaxSessions()).isEqualTo(10_000);
		assertThat(defaults.getMaxWaiters()).isEqualTo(1_000);
		assertThat(defaults.getRecheckInterval()).isEqualTo(Duration.ofSeconds(1));
		assertThatThrownBy(() -> LockSettings.builder()
			.leaseTime(Duration.ofSeconds(10))
			.renewalInterval(Duration.ofSeconds(10))
			.build()).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> LockSettings.builder().maxSessions(0).build())
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> LockSettings.builder().maxWaiters(0).build())
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void errorCodesFollowTheCoreNamingScheme() {
		assertThat(LockErrorCode.LOCK_LOST.getCode()).isEqualTo("ER-LOCK-001");
		assertThat(LockErrorCode.WAITER_BUDGET_EXHAUSTED.getCode()).isEqualTo("ER-LOCK-002");
		assertThat(LockErrorCode.LOCK_USAGE.getCode()).isEqualTo("ER-LOCK-003");
		assertThat(LockErrorCode.LOCK_INTERRUPTED.getCode()).isEqualTo("ER-LOCK-004");
		assertThat(LockErrorCode.LOCK_NOT_ACQUIRED.getCode()).isEqualTo("ER-LOCK-005");
		assertThat(LockErrorCode.SESSION_BUDGET_EXHAUSTED.getCode()).isEqualTo("ER-LOCK-006");
		assertThat(LockErrorCode.LOCK_MANAGER_CLOSED.getCode()).isEqualTo("ER-LOCK-007");
		assertThat(LockErrorCode.CLOCK_DRIFT_DETECTED.getCode()).isEqualTo("ER-LOCK-008");
	}

	@Test
	void exceptionsCarryCodesAndContext() {
		LockLostException lost = new LockLostException("gone");
		assertThat(lost.getMessage()).contains("ER-LOCK-001").contains("gone");
		LockInterruptedException interrupted = new LockInterruptedException("order:1");
		assertThat(interrupted.getMessage()).contains("ER-LOCK-004").contains("order:1");
		LockNotAcquiredException notAcquired = new LockNotAcquiredException("order:1");
		assertThat(notAcquired.getLockName()).isEqualTo("order:1");
		assertThat(notAcquired.getMessage()).contains("ER-LOCK-005");
		LockResultUnknownException unknown = new LockResultUnknownException("test-instance", "order:1", "token-1",
				"acquire timed out", new RuntimeException("boom"));
		assertThat(unknown.getLockName()).isEqualTo("order:1");
		assertThat(unknown.getOwnerToken()).isEqualTo("token-1");
		assertThat(unknown.getErrorCode()).isEqualTo(EasyRedisErrorCode.RESULT_UNKNOWN);
	}

	@Test
	void acquireArgumentValidation() {
		LockTestSupport.StubClient stub = new LockTestSupport.StubClient();
		EasyRedisLock lock = EasyRedisLocks.create(stub.client());
		assertThatThrownBy(() -> lock.tryAcquire(" ", Duration.ofSeconds(1)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> lock.tryAcquire("order:1", Duration.ZERO))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> lock.tryAcquire("order:1", Duration.ofSeconds(-1)))
			.isInstanceOf(IllegalArgumentException.class);
		lock.close();
	}

	@Test
	void stateMachineCoversAllDocumentedStates() {
		assertThat(LockState.values()).containsExactly(LockState.ACQUIRING, LockState.HELD, LockState.LOST,
				LockState.RELEASE_UNKNOWN, LockState.RELEASED);
	}

}

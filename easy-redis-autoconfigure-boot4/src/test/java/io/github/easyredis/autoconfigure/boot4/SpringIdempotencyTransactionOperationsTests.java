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
package io.github.easyredis.autoconfigure.boot4;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpringIdempotencyTransactionOperationsTests {

	@Test
	void commitRunsAfterCommitOnce() throws Exception {
		TestTransactionManager manager = new TestTransactionManager();
		SpringIdempotencyTransactionOperations adapter = new SpringIdempotencyTransactionOperations(manager);
		AtomicInteger afterCommit = new AtomicInteger();
		String result = adapter.execute(context -> {
			context.afterCommit(afterCommit::incrementAndGet);
			return "ok";
		});
		assertThat(result).isEqualTo("ok");
		assertThat(afterCommit.get()).isEqualTo(1);
		assertThat(manager.commits.get()).isEqualTo(1);
		assertThat(manager.rollbacks.get()).isZero();
	}

	@Test
	void rollbackNeverRunsAfterCommit() {
		TestTransactionManager manager = new TestTransactionManager();
		SpringIdempotencyTransactionOperations adapter = new SpringIdempotencyTransactionOperations(manager);
		AtomicInteger afterCommit = new AtomicInteger();
		IllegalStateException business = new IllegalStateException("rollback");
		assertThatThrownBy(() -> adapter.execute(context -> {
			context.afterCommit(afterCommit::incrementAndGet);
			throw business;
		})).isSameAs(business);
		assertThat(afterCommit.get()).isZero();
		assertThat(manager.commits.get()).isZero();
		assertThat(manager.rollbacks.get()).isEqualTo(1);
	}

	@Test
	void afterCommitFailureRemainsVisible() {
		TestTransactionManager manager = new TestTransactionManager();
		SpringIdempotencyTransactionOperations adapter = new SpringIdempotencyTransactionOperations(manager);
		IllegalStateException completion = new IllegalStateException("completion unknown");
		assertThatThrownBy(() -> adapter.execute(context -> {
			context.afterCommit(() -> {
				throw completion;
			});
			return "committed";
		})).isSameAs(completion);
		assertThat(manager.commits.get()).isEqualTo(1);
	}

	@Test
	void checkedBusinessExceptionIsUnwrappedAndRollsBack() {
		TestTransactionManager manager = new TestTransactionManager();
		SpringIdempotencyTransactionOperations adapter = new SpringIdempotencyTransactionOperations(manager);
		Exception business = new Exception("checked");
		assertThatThrownBy(() -> adapter.execute(context -> {
			throw business;
		})).isSameAs(business);
		assertThat(manager.rollbacks.get()).isEqualTo(1);
	}

	private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

		private static final long serialVersionUID = 1L;

		private final AtomicInteger commits = new AtomicInteger();

		private final AtomicInteger rollbacks = new AtomicInteger();

		@Override
		protected Object doGetTransaction() {
			return new Object();
		}

		@Override
		protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
			this.commits.incrementAndGet();
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
			this.rollbacks.incrementAndGet();
		}

	}

}

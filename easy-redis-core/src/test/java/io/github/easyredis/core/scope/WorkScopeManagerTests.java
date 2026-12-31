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
package io.github.easyredis.core.scope;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.ScopeInvalidatedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * WorkScope lifecycle tests: explicit async propagation, nesting, failure paths, repeated
 * close, drain and leak (drain-timeout invalidation) behavior.
 *
 * @author Easy Redis contributors
 */
class WorkScopeManagerTests {

	private final WorkScopeManager manager = new WorkScopeManager("orders");

	@Test
	void synchronousExecuteActivatesContextAndReleasesExactlyOnce() throws Exception {
		EasyRedisWorkScope scope = this.manager.openScope();
		AtomicReference<CommandContext> seen = new AtomicReference<>();
		Integer result = scope.execute(() -> {
			seen.set(CommandContext.current());
			assertThat(this.manager.activeReferences()).isEqualTo(1);
			return 42;
		});
		assertThat(result).isEqualTo(42);
		assertThat(seen.get().getScopeId()).isEqualTo(scope.scopeId());
		assertThat(CommandContext.current()).isNull();
		assertThat(this.manager.activeReferences()).isZero();
		scope.close();
	}

	@Test
	void synchronousExecuteFailureReleasesTheReference() {
		EasyRedisWorkScope scope = this.manager.openScope();
		assertThatThrownBy(() -> scope.execute(() -> {
			throw new IllegalStateException("boom");
		})).isInstanceOf(IllegalStateException.class);
		assertThat(CommandContext.current()).isNull();
		assertThat(this.manager.activeReferences()).isZero();
		scope.close();
	}

	@Test
	void defaultExecuteSupportsCustomScopeImplementations() throws Exception {
		EasyRedisWorkScope delegate = this.manager.openScope();
		EasyRedisWorkScope custom = new EasyRedisWorkScope() {
			@Override
			public String scopeId() {
				return delegate.scopeId();
			}

			@Override
			public WorkToken capture() {
				return delegate.capture();
			}

			@Override
			public boolean isAccepting() {
				return delegate.isAccepting();
			}

			@Override
			public void close() {
				delegate.close();
			}
		};
		assertThat(custom.execute(() -> CommandContext.current().getScopeId())).isEqualTo(delegate.scopeId());
		assertThat(CommandContext.current()).isNull();
		assertThat(this.manager.activeReferences()).isZero();
		custom.close();
	}

	@Test
	void captureRunAndCloseReleaseExactlyOnce() {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken token = scope.capture();
		assertThat(this.manager.activeReferences()).isEqualTo(1);
		AtomicReference<CommandContext> seen = new AtomicReference<>();
		token.run(() -> seen.set(CommandContext.current()));
		assertThat(seen.get()).isNotNull();
		assertThat(seen.get().getScopeId()).isEqualTo(scope.scopeId());
		assertThat(CommandContext.current()).isNull();
		assertThat(this.manager.activeReferences()).isZero();
		// repeated close after run is a no-op, never a double release
		token.close();
		assertThat(this.manager.activeReferences()).isZero();
	}

	@Test
	void concurrentTokenCloseReleasesExactlyOnce() throws InterruptedException {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken token = scope.capture();
		int threadCount = 16;
		CountDownLatch ready = new CountDownLatch(threadCount);
		CountDownLatch start = new CountDownLatch(1);
		AtomicReference<Throwable> failure = new AtomicReference<>();
		Thread[] threads = new Thread[threadCount];
		for (int i = 0; i < threadCount; i++) {
			threads[i] = new Thread(() -> {
				ready.countDown();
				try {
					if (!start.await(5, TimeUnit.SECONDS)) {
						throw new IllegalStateException("timed out waiting to close token");
					}
					token.close();
				}
				catch (Throwable ex) {
					failure.compareAndSet(null, ex);
				}
			});
			threads[i].start();
		}
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		start.countDown();
		for (Thread thread : threads) {
			thread.join(5000);
			assertThat(thread.isAlive()).isFalse();
		}
		assertThat(failure.get()).isNull();
		assertThat(token.isValid()).isFalse();
		assertThat(this.manager.activeReferences()).isZero();
		scope.close();
	}

	@Test
	void taskFailureStillReleasesTheReference() {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken token = scope.capture();
		assertThatThrownBy(() -> token.run(() -> {
			throw new IllegalStateException("boom");
		})).isInstanceOf(IllegalStateException.class);
		assertThat(this.manager.activeReferences()).isZero();
		scope.close();
	}

	@Test
	void tokenIsSingleUse() throws Exception {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken token = scope.capture();
		assertThat(token.call(() -> 41 + 1)).isEqualTo(42);
		assertThatThrownBy(() -> token.run(() -> {
		})).isInstanceOf(IllegalStateException.class).hasMessageContaining("single-use");
		scope.close();
	}

	@Test
	void captureAfterScopeCloseIsRejectedAndLeaksNothing() {
		EasyRedisWorkScope scope = this.manager.openScope();
		scope.close();
		assertThatThrownBy(scope::capture).isInstanceOf(ScopeInvalidatedException.class)
			.hasMessageContaining("no longer accepts work");
		assertThat(this.manager.activeReferences()).isZero();
		// close is idempotent
		scope.close();
	}

	@Test
	void asyncPropagationIsExplicitAndNeverInheritsAcrossThreads() throws Exception {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken token = scope.capture();
		CountDownLatch ran = new CountDownLatch(1);
		AtomicReference<CommandContext> inThread = new AtomicReference<>();
		Thread worker = new Thread(() -> {
			// without the token the context does NOT leak into another thread
			inThread.set(CommandContext.current());
			token.run(ran::countDown);
		});
		worker.start();
		assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
		worker.join(5000);
		assertThat(inThread.get()).isNull();
		assertThat(this.manager.activeReferences()).isZero();
		scope.close();
	}

	@Test
	void nestedActivationRestoresTheOuterContext() {
		CommandContext outer = CommandContext.of("orders", "outer");
		CommandContext inner = CommandContext.of("orders", "inner");
		try (CommandContext.Activation outerActivation = outer.activate()) {
			assertThat(CommandContext.current()).isSameAs(outer);
			try (CommandContext.Activation innerActivation = inner.activate()) {
				assertThat(CommandContext.current()).isSameAs(inner);
			}
			assertThat(CommandContext.current()).isSameAs(outer);
		}
		assertThat(CommandContext.current()).isNull();
	}

	@Test
	void stopAcceptingRejectsNewRootsButKeepsCapturedWorkAlive() {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken token = scope.capture();
		this.manager.stopAccepting();
		assertThatThrownBy(this.manager::openScope).isInstanceOf(ScopeInvalidatedException.class)
			.hasMessageContaining("draining");
		// already captured work still runs
		token.run(() -> {
		});
		assertThat(this.manager.activeReferences()).isZero();
	}

	@Test
	void drainWaitsForReferencesToComplete() throws Exception {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken token = scope.capture();
		scope.close();
		Thread closer = new Thread(() -> {
			try {
				Thread.sleep(100);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			token.close();
		});
		closer.start();
		assertThat(this.manager.drain(Duration.ofSeconds(5))).isTrue();
		closer.join(5000);
		assertThat(this.manager.activeReferences()).isZero();
	}

	@Test
	void oneReleaseWakesEveryDrainWaiter() throws Exception {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken token = scope.capture();
		scope.close();
		CountDownLatch ready = new CountDownLatch(2);
		AtomicReference<Boolean> first = new AtomicReference<>();
		AtomicReference<Boolean> second = new AtomicReference<>();
		Thread firstDrainer = new Thread(() -> {
			ready.countDown();
			first.set(this.manager.drain(Duration.ofSeconds(5)));
		});
		Thread secondDrainer = new Thread(() -> {
			ready.countDown();
			second.set(this.manager.drain(Duration.ofSeconds(5)));
		});
		firstDrainer.start();
		secondDrainer.start();
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (firstDrainer.getState() != Thread.State.TIMED_WAITING
				|| secondDrainer.getState() != Thread.State.TIMED_WAITING) {
			assertThat(System.nanoTime() < deadline).as("both drainers reach the drain wait").isTrue();
			Thread.sleep(10L);
		}
		token.close();
		firstDrainer.join(5000);
		secondDrainer.join(5000);
		assertThat(first.get()).isTrue();
		assertThat(second.get()).isTrue();
		assertThat(this.manager.activeReferences()).isZero();
	}

	@Test
	void drainTimeoutInvalidatesLeakedTokensAndLaterUseFailsFast() {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken leaked = scope.capture();
		scope.close();
		assertThat(this.manager.drain(Duration.ofMillis(50))).isFalse();
		assertThatThrownBy(() -> leaked.run(() -> {
		})).isInstanceOf(ScopeInvalidatedException.class).hasMessageContaining("drain timeout");
		// the failed run consumed the token and released its reference; close is a no-op
		leaked.close();
		assertThat(this.manager.activeReferences()).isZero();
	}

	@Test
	void interruptedDrainInvalidatesLeakedTokensAndPreservesTheInterruptFlag() throws Exception {
		EasyRedisWorkScope scope = this.manager.openScope();
		WorkToken leaked = scope.capture();
		scope.close();
		AtomicReference<Boolean> drained = new AtomicReference<>();
		AtomicReference<Boolean> interruptKept = new AtomicReference<>();
		Thread drainer = new Thread(() -> {
			drained.set(this.manager.drain(Duration.ofSeconds(30)));
			interruptKept.set(Thread.currentThread().isInterrupted());
		});
		drainer.start();
		// wait until the drainer is parked inside drain before interrupting
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (drainer.getState() != Thread.State.WAITING && drainer.getState() != Thread.State.TIMED_WAITING) {
			assertThat(System.nanoTime() < deadline).as("drainer reaches the drain wait").isTrue();
			Thread.sleep(10L);
		}
		drainer.interrupt();
		drainer.join(5000);
		assertThat(drained.get()).isFalse();
		assertThat(interruptKept.get()).isTrue();
		assertThatThrownBy(() -> leaked.run(() -> {
		})).isInstanceOf(ScopeInvalidatedException.class);
		// the failed run consumed the token and released its reference
		leaked.close();
		assertThat(this.manager.activeReferences()).isZero();
	}

	@Test
	void workScopesJoinsAmbientContextOrOpensShortLivedRoot() {
		AtomicReference<String> scopeInside = new AtomicReference<>();
		String result = WorkScopes.execute(this.manager, () -> {
			scopeInside.set(CommandContext.current().getScopeId());
			return "done";
		});
		assertThat(result).isEqualTo("done");
		assertThat(scopeInside.get()).startsWith("orders-");
		assertThat(CommandContext.current()).isNull();
		assertThat(this.manager.activeReferences()).isZero();
		// ambient context: no new root is opened
		CommandContext ambient = CommandContext.of("orders", "ambient");
		try (CommandContext.Activation activation = ambient.activate()) {
			WorkScopes.execute(this.manager, () -> assertThat(CommandContext.current()).isSameAs(ambient));
		}
	}

}

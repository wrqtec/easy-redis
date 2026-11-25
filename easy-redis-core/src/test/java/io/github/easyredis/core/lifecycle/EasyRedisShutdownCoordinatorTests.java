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
package io.github.easyredis.core.lifecycle;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.scope.WorkToken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * Tests for {@link EasyRedisShutdownCoordinator}.
 *
 * @author Easy Redis contributors
 */
class EasyRedisShutdownCoordinatorTests {

	@Test
	void shutdownRunsPhasesInOrderAndDrainsCleanly() {
		WorkScopeManager scopeManager = new WorkScopeManager("order-test");
		List<String> calls = Collections.synchronizedList(new ArrayList<>());
		List<NamedCloseable> ingress = Arrays.asList(NamedCloseable.of("ingress-1", () -> calls.add("ingress-1")),
				NamedCloseable.of("ingress-2", () -> calls.add("ingress-2")));
		List<NamedCloseable> releasers = Arrays.asList(NamedCloseable.of("release-1", () -> {
			assertThat(scopeManager.isAccepting()).isFalse();
			calls.add("release-1");
		}), NamedCloseable.of("release-2", () -> calls.add("release-2")));
		EasyRedisShutdownCoordinator coordinator = new EasyRedisShutdownCoordinator("order-test", scopeManager, ingress,
				releasers);

		ShutdownReport report = coordinator.shutdown(Duration.ofSeconds(5));

		assertThat(calls).containsExactly("ingress-1", "ingress-2", "release-1", "release-2");
		assertThat(report.isDrainedCleanly()).isTrue();
		assertThat(report.getActiveReferencesAtForceTime()).isEqualTo(-1);
		assertThat(report.getUncompletedPhases()).isEmpty();
		assertThat(report.getFailures()).isEmpty();
		assertThat(report.getDrainTimeout()).isEqualTo(Duration.ofSeconds(5));
		assertThat(report.getInstanceName()).isEqualTo("order-test");
		assertThat(report.getPhaseDurations().keySet()).containsExactly(ShutdownPhase.STOP_INGRESS,
				ShutdownPhase.STOP_ACCEPTING, ShutdownPhase.DRAIN, ShutdownPhase.RELEASE_RESOURCES, ShutdownPhase.DONE);
		assertThat(report.getTotalDuration()).isGreaterThanOrEqualTo(Duration.ZERO);
		assertThat(report.toString()).contains("order-test").doesNotContain("password");
	}

	@Test
	void concurrentShutdownCallsShareOneRun() throws Exception {
		WorkScopeManager scopeManager = new WorkScopeManager("idempotent-test");
		AtomicInteger ingressCalls = new AtomicInteger();
		AtomicInteger releaseCalls = new AtomicInteger();
		EasyRedisShutdownCoordinator coordinator = new EasyRedisShutdownCoordinator("idempotent-test", scopeManager,
				Collections.singletonList(NamedCloseable.of("ingress", ingressCalls::incrementAndGet)),
				Collections.singletonList(NamedCloseable.of("release", releaseCalls::incrementAndGet)));

		int threads = 10;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<ShutdownReport> reports = Collections.synchronizedList(new ArrayList<>());
		List<Thread> workers = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			Thread thread = new Thread(() -> {
				ready.countDown();
				try {
					go.await();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					return;
				}
				reports.add(coordinator.shutdown(Duration.ofSeconds(2)));
			});
			workers.add(thread);
			thread.start();
		}
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		go.countDown();
		for (Thread worker : workers) {
			worker.join(5000);
		}

		assertThat(reports).hasSize(threads);
		ShutdownReport first = reports.get(0);
		assertThat(reports).allMatch((report) -> report == first);
		assertThat(ingressCalls).hasValue(1);
		assertThat(releaseCalls).hasValue(1);
		assertThat(first.isDrainedCleanly()).isTrue();
	}

	@Test
	void failingHookIsRecordedAndLaterPhasesStillRun() {
		WorkScopeManager scopeManager = new WorkScopeManager("failure-test");
		List<String> calls = Collections.synchronizedList(new ArrayList<>());
		List<NamedCloseable> ingress = Arrays.asList(NamedCloseable.of("bad-ingress", () -> {
			throw new IllegalStateException("boom");
		}), NamedCloseable.of("good-ingress", () -> calls.add("good-ingress")));
		List<NamedCloseable> releasers = Collections.singletonList(NamedCloseable.of("bad-release", () -> {
			throw new IllegalStateException("kaboom");
		}));
		EasyRedisShutdownCoordinator coordinator = new EasyRedisShutdownCoordinator("failure-test", scopeManager,
				ingress, releasers);

		ShutdownReport report = coordinator.shutdown(Duration.ofSeconds(2));

		assertThat(calls).containsExactly("good-ingress");
		assertThat(report.isDrainedCleanly()).isTrue();
		assertThat(report.getFailures()).containsExactly("STOP_INGRESS:bad-ingress:IllegalStateException",
				"RELEASE_RESOURCES:bad-release:IllegalStateException");
		assertThat(report.getUncompletedPhases()).containsExactly(ShutdownPhase.STOP_INGRESS,
				ShutdownPhase.RELEASE_RESOURCES);
		assertThat(report.getPhaseDurations()).containsKey(ShutdownPhase.DONE);
	}

	@Test
	void drainTimeoutForcesCompletionAndReportsLeakedReferences() throws Exception {
		WorkScopeManager scopeManager = new WorkScopeManager("force-test");
		EasyRedisWorkScope scope = scopeManager.openScope();
		WorkToken leaked = scope.capture();
		AtomicInteger releaseCalls = new AtomicInteger();
		EasyRedisShutdownCoordinator coordinator = new EasyRedisShutdownCoordinator("force-test", scopeManager,
				Collections.<NamedCloseable>emptyList(),
				Collections.singletonList(NamedCloseable.of("release", releaseCalls::incrementAndGet)));
		try {
			ShutdownReport report = coordinator.shutdown(Duration.ofMillis(100));

			assertThat(report.isDrainedCleanly()).isFalse();
			assertThat(report.getActiveReferencesAtForceTime()).isEqualTo(1);
			assertThat(report.getPhaseDurations()).containsKey(ShutdownPhase.FORCE_COMPLETE);
			assertThat(releaseCalls).hasValue(1);
			assertThat(report.getUncompletedPhases()).isEmpty();
		}
		finally {
			leaked.close();
		}
	}

	@Test
	void drainCompletesWhenWorkFinishesDuringDrain() {
		WorkScopeManager scopeManager = new WorkScopeManager("clean-drain-test");
		EasyRedisWorkScope scope = scopeManager.openScope();
		WorkToken token = scope.capture();
		Thread closer = new Thread(() -> {
			try {
				Thread.sleep(50);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			token.close();
		});
		EasyRedisShutdownCoordinator coordinator = new EasyRedisShutdownCoordinator("clean-drain-test", scopeManager,
				Collections.<NamedCloseable>emptyList(), Collections.<NamedCloseable>emptyList());
		closer.start();
		ShutdownReport report = coordinator.shutdown(Duration.ofSeconds(5));

		assertThat(report.isDrainedCleanly()).isTrue();
		assertThat(report.getPhaseDurations()).doesNotContainKey(ShutdownPhase.FORCE_COMPLETE);
	}

	@Test
	void invalidArgumentsAreRejected() {
		WorkScopeManager scopeManager = new WorkScopeManager("args-test");
		assertThatIllegalArgumentException().isThrownBy(() -> new EasyRedisShutdownCoordinator(null, scopeManager,
				Collections.<NamedCloseable>emptyList(), Collections.<NamedCloseable>emptyList()));
		assertThatIllegalArgumentException().isThrownBy(() -> new EasyRedisShutdownCoordinator("args-test", null,
				Collections.<NamedCloseable>emptyList(), Collections.<NamedCloseable>emptyList()));
		assertThatIllegalArgumentException().isThrownBy(() -> new EasyRedisShutdownCoordinator("args-test",
				scopeManager, null, Collections.<NamedCloseable>emptyList()));
		EasyRedisShutdownCoordinator coordinator = new EasyRedisShutdownCoordinator("args-test", scopeManager,
				Collections.<NamedCloseable>emptyList(), Collections.<NamedCloseable>emptyList());
		assertThatIllegalArgumentException().isThrownBy(() -> coordinator.shutdown(null));
		assertThatIllegalArgumentException().isThrownBy(() -> coordinator.shutdown(Duration.ofMillis(-1)));
		assertThat(coordinator.isShutdownInitiated()).isFalse();
		assertThat(coordinator.shutdown(Duration.ofSeconds(1)).isDrainedCleanly()).isTrue();
		assertThat(coordinator.isShutdownInitiated()).isTrue();
	}

}

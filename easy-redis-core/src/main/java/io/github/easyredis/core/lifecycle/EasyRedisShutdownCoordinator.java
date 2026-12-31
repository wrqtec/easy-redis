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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.scope.WorkScopeManager;

/**
 * Drives the bounded graceful shutdown of one instance (design §14, ER-133). The phase
 * order is fixed: {@link ShutdownPhase#STOP_INGRESS STOP_INGRESS} (registered ingress
 * stoppers) → {@link ShutdownPhase#STOP_ACCEPTING STOP_ACCEPTING} →
 * {@link ShutdownPhase#DRAIN DRAIN} (bounded by the drain timeout; on timeout remaining
 * scopes are invalidated by the {@link WorkScopeManager}) →
 * {@link ShutdownPhase#FORCE_COMPLETE FORCE_COMPLETE} (only when the drain timed out) →
 * {@link ShutdownPhase#RELEASE_RESOURCES RELEASE_RESOURCES} (registered resource
 * releasers) → {@link ShutdownPhase#DONE DONE}.
 *
 * <p>
 * Shutdown is idempotent and single-flight: concurrent {@link #shutdown(Duration)
 * shutdown} calls wait for the one run in progress and every caller observes the same
 * {@link ShutdownReport}. Shutdown is also best-effort: a failing hook or phase is
 * recorded in the report and logged, but never aborts later phases — an enterprise
 * shutdown must always reach resource release.
 *
 * <p>
 * This coordinator deliberately does not close the connection factory or Lettuce
 * {@code ClientResources}: those are owned by the transport layer and are released by the
 * client wiring (default via the client {@code close()} path), which can register a
 * resource releaser hook if a different order is required.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisShutdownCoordinator {

	private static final Logger logger = LoggerFactory.getLogger(EasyRedisShutdownCoordinator.class);

	private final String instanceName;

	private final WorkScopeManager scopeManager;

	private final List<NamedCloseable> ingressStoppers;

	private final List<NamedCloseable> resourceReleasers;

	private final AtomicReference<CompletableFuture<ShutdownReport>> shutdownFuture = new AtomicReference<>();

	/**
	 * Create the coordinator for one instance.
	 * @param instanceName the logical instance name
	 * @param scopeManager the work-scope manager owning admission and drain
	 * @param ingressStoppers hooks that detach traffic, run in list order, never
	 * {@code null}
	 * @param resourceReleasers hooks that release resources after the drain, run in list
	 * order, never {@code null}
	 */
	public EasyRedisShutdownCoordinator(String instanceName, WorkScopeManager scopeManager,
			List<NamedCloseable> ingressStoppers, List<NamedCloseable> resourceReleasers) {
		if (instanceName == null) {
			throw new IllegalArgumentException("instanceName must not be null");
		}
		if (scopeManager == null) {
			throw new IllegalArgumentException("scopeManager must not be null");
		}
		if (ingressStoppers == null || resourceReleasers == null) {
			throw new IllegalArgumentException("hook lists must not be null");
		}
		this.instanceName = instanceName;
		this.scopeManager = scopeManager;
		this.ingressStoppers = new ArrayList<>(ingressStoppers);
		this.resourceReleasers = new ArrayList<>(resourceReleasers);
	}

	/**
	 * Run the shutdown once. Concurrent and repeated calls block until the single run
	 * completes and return its report; the first call's drain timeout wins.
	 * @param drainTimeout the maximum time admitted work is allowed to finish
	 * @return the shutdown report, never {@code null}
	 */
	public ShutdownReport shutdown(Duration drainTimeout) {
		if (drainTimeout == null || drainTimeout.isNegative()) {
			throw new IllegalArgumentException("drainTimeout must not be null or negative");
		}
		CompletableFuture<ShutdownReport> future = this.shutdownFuture.get();
		if (future == null) {
			CompletableFuture<ShutdownReport> candidate = new CompletableFuture<>();
			if (this.shutdownFuture.compareAndSet(null, candidate)) {
				try {
					candidate.complete(doShutdown(drainTimeout));
				}
				catch (Throwable ex) {
					// doShutdown is designed to be best-effort and never throw; guard so
					// waiters are still released on a catastrophic failure.
					candidate.completeExceptionally(ex);
				}
			}
			future = this.shutdownFuture.get();
		}
		return future.join();
	}

	/**
	 * Whether shutdown has been initiated.
	 * @return true once {@link #shutdown(Duration) shutdown} was called
	 */
	public boolean isShutdownInitiated() {
		return this.shutdownFuture.get() != null;
	}

	private ShutdownReport doShutdown(Duration drainTimeout) {
		long startNanos = System.nanoTime();
		Map<ShutdownPhase, Duration> phaseDurations = new LinkedHashMap<>();
		List<ShutdownPhase> uncompletedPhases = new ArrayList<>();
		List<String> failures = new ArrayList<>();
		boolean drainedCleanly = true;
		int activeReferencesAtForceTime = -1;

		runHooks(ShutdownPhase.STOP_INGRESS, this.ingressStoppers, phaseDurations, uncompletedPhases, failures);

		long phaseStart = System.nanoTime();
		logger.info("[{}] shutdown phase -> {}", this.instanceName, ShutdownPhase.STOP_ACCEPTING);
		try {
			this.scopeManager.stopAccepting();
		}
		catch (Throwable ex) {
			recordFailure(ShutdownPhase.STOP_ACCEPTING, "work-scope-manager", ex, uncompletedPhases, failures);
		}
		phaseDurations.put(ShutdownPhase.STOP_ACCEPTING, elapsedSince(phaseStart));

		phaseStart = System.nanoTime();
		logger.info("[{}] shutdown phase -> {}", this.instanceName, ShutdownPhase.DRAIN);
		try {
			drainedCleanly = this.scopeManager.drain(drainTimeout);
		}
		catch (Throwable ex) {
			drainedCleanly = false;
			recordFailure(ShutdownPhase.DRAIN, "work-scope-manager", ex, uncompletedPhases, failures);
		}
		phaseDurations.put(ShutdownPhase.DRAIN, elapsedSince(phaseStart));

		if (!drainedCleanly) {
			phaseStart = System.nanoTime();
			logger.warn("[{}] shutdown phase -> {} (drain did not complete within {})", this.instanceName,
					ShutdownPhase.FORCE_COMPLETE, drainTimeout);
			activeReferencesAtForceTime = this.scopeManager.activeReferences();
			logger.warn("[{}] {} work reference(s) still active at force time; remaining scopes invalidated",
					this.instanceName, activeReferencesAtForceTime);
			phaseDurations.put(ShutdownPhase.FORCE_COMPLETE, elapsedSince(phaseStart));
		}

		runHooks(ShutdownPhase.RELEASE_RESOURCES, this.resourceReleasers, phaseDurations, uncompletedPhases, failures);

		phaseStart = System.nanoTime();
		logger.info("[{}] shutdown phase -> {}", this.instanceName, ShutdownPhase.DONE);
		phaseDurations.put(ShutdownPhase.DONE, elapsedSince(phaseStart));

		ShutdownReport report = new ShutdownReport(this.instanceName, drainTimeout, phaseDurations, drainedCleanly,
				activeReferencesAtForceTime, uncompletedPhases, failures, elapsedSince(startNanos));
		logger.info("[{}] shutdown finished: {}", this.instanceName, report);
		return report;
	}

	private void runHooks(ShutdownPhase phase, List<NamedCloseable> hooks, Map<ShutdownPhase, Duration> phaseDurations,
			List<ShutdownPhase> uncompletedPhases, List<String> failures) {
		long phaseStart = System.nanoTime();
		logger.info("[{}] shutdown phase -> {}", this.instanceName, phase);
		for (NamedCloseable hook : hooks) {
			try {
				hook.close();
			}
			catch (Throwable ex) {
				recordFailure(phase, hook.name(), ex, uncompletedPhases, failures);
			}
		}
		phaseDurations.put(phase, elapsedSince(phaseStart));
	}

	private void recordFailure(ShutdownPhase phase, String hookName, Throwable ex,
			List<ShutdownPhase> uncompletedPhases, List<String> failures) {
		logger.warn("[{}] shutdown hook '{}' in phase {} failed ({}); continuing best-effort", this.instanceName,
				hookName, phase, ex.getClass().getSimpleName());
		failures.add(phase + ":" + hookName + ":" + ex.getClass().getSimpleName());
		if (!uncompletedPhases.contains(phase)) {
			uncompletedPhases.add(phase);
		}
	}

	private static Duration elapsedSince(long startNanos) {
		return Duration.ofNanos(Math.max(System.nanoTime() - startNanos, 0L));
	}

}

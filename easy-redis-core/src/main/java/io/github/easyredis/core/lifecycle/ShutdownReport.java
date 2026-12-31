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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable outcome of one {@link EasyRedisShutdownCoordinator#shutdown(Duration)
 * shutdown} run. Records the configured drain timeout, the wall-clock time spent in every
 * phase that was entered, whether the drain finished cleanly, how many work references
 * were still active when the drain timed out, which phases completed with failures, and
 * every hook failure. The report contains no sensitive data: hook names are
 * operator-chosen labels and failures carry only simple exception class names, never
 * messages.
 *
 * @author Easy Redis contributors
 */
public final class ShutdownReport {

	private final String instanceName;

	private final Duration drainTimeout;

	private final Map<ShutdownPhase, Duration> phaseDurations;

	private final boolean drainedCleanly;

	private final int activeReferencesAtForceTime;

	private final List<ShutdownPhase> uncompletedPhases;

	private final List<String> failures;

	private final Duration totalDuration;

	ShutdownReport(String instanceName, Duration drainTimeout, Map<ShutdownPhase, Duration> phaseDurations,
			boolean drainedCleanly, int activeReferencesAtForceTime, List<ShutdownPhase> uncompletedPhases,
			List<String> failures, Duration totalDuration) {
		this.instanceName = instanceName;
		this.drainTimeout = drainTimeout;
		this.phaseDurations = Collections.unmodifiableMap(new LinkedHashMap<>(phaseDurations));
		this.drainedCleanly = drainedCleanly;
		this.activeReferencesAtForceTime = activeReferencesAtForceTime;
		this.uncompletedPhases = Collections.unmodifiableList(new ArrayList<>(uncompletedPhases));
		this.failures = Collections.unmodifiableList(new ArrayList<>(failures));
		this.totalDuration = totalDuration;
	}

	/**
	 * Return the instance that was shut down.
	 * @return the instance name
	 */
	public String getInstanceName() {
		return this.instanceName;
	}

	/**
	 * Return the drain timeout the shutdown was bounded by.
	 * @return the drain timeout
	 */
	public Duration getDrainTimeout() {
		return this.drainTimeout;
	}

	/**
	 * Return the wall-clock duration of every phase that was entered, in execution order.
	 * {@link ShutdownPhase#FORCE_COMPLETE FORCE_COMPLETE} is absent when the drain
	 * completed cleanly.
	 * @return an unmodifiable, insertion-ordered map of phase durations
	 */
	public Map<ShutdownPhase, Duration> getPhaseDurations() {
		return this.phaseDurations;
	}

	/**
	 * Whether every admitted work reference completed before the drain timeout.
	 * @return true when the drain was clean
	 */
	public boolean isDrainedCleanly() {
		return this.drainedCleanly;
	}

	/**
	 * Return how many work references were still active when the drain timed out and
	 * remaining scopes were invalidated, or {@code -1} when the drain completed cleanly
	 * and no force completion happened.
	 * @return the reference count at force time, or {@code -1}
	 */
	public int getActiveReferencesAtForceTime() {
		return this.activeReferencesAtForceTime;
	}

	/**
	 * Return the phases that were entered but did not complete cleanly (a hook threw or
	 * the phase itself failed). Empty on a flawless shutdown.
	 * @return an unmodifiable list of uncompleted phases
	 */
	public List<ShutdownPhase> getUncompletedPhases() {
		return this.uncompletedPhases;
	}

	/**
	 * Return one sanitized entry per hook or phase failure, formatted as
	 * {@code phase:name:ErrorType}. Never contains exception messages or credentials.
	 * @return an unmodifiable list of failure entries
	 */
	public List<String> getFailures() {
		return this.failures;
	}

	/**
	 * Return the total wall-clock duration of the shutdown.
	 * @return the total duration
	 */
	public Duration getTotalDuration() {
		return this.totalDuration;
	}

	@Override
	public String toString() {
		return "ShutdownReport{instance=" + this.instanceName + ", drainTimeout=" + this.drainTimeout
				+ ", drainedCleanly=" + this.drainedCleanly + ", activeReferencesAtForceTime="
				+ this.activeReferencesAtForceTime + ", uncompletedPhases=" + this.uncompletedPhases + ", failures="
				+ this.failures + ", totalDuration=" + this.totalDuration + "}";
	}

}

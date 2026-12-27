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

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;

import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.observability.EasyRedisObservations;

/**
 * Micrometer Observation binding for easy-redis commands. When a Micrometer Tracing
 * {@code ObservationHandler} is registered, each observation becomes a client span. Other
 * Observation handlers can consume the same bounded attributes without easy-redis taking
 * a dependency on a particular tracer.
 *
 * @author Easy Redis contributors
 */
public final class MicrometerEasyRedisObservation implements EasyRedisObservation {

	private final ObservationRegistry registry;

	/**
	 * Create the binding.
	 * @param registry application observation registry, never {@code null}
	 */
	public MicrometerEasyRedisObservation(ObservationRegistry registry) {
		if (registry == null) {
			throw new IllegalArgumentException("registry must not be null");
		}
		this.registry = registry;
	}

	@Override
	public CommandObservation start(String instanceName, String operation) {
		Observation observation = Observation.createNotStarted(EasyRedisObservations.NAME, this.registry)
			.contextualName(operation)
			.lowCardinalityKeyValue(EasyRedisObservations.TAG_OPERATION, operation)
			.lowCardinalityKeyValue(EasyRedisObservations.TAG_DB_SYSTEM, EasyRedisObservations.DB_SYSTEM_REDIS)
			.lowCardinalityKeyValue(EasyRedisObservations.TAG_INSTANCE, instanceName)
			.lowCardinalityKeyValue(EasyRedisObservations.TAG_COMMAND, operation)
			.start();
		return new MicrometerCommandObservation(observation);
	}

	private static final class MicrometerCommandObservation implements CommandObservation {

		private final Observation observation;

		private MicrometerCommandObservation(Observation observation) {
			this.observation = observation;
		}

		@Override
		public Scope openScope() {
			Observation.Scope scope = this.observation.openScope();
			return scope::close;
		}

		@Override
		public void error(Throwable error) {
			this.observation.error(EasyRedisObservations.sanitizeError(error));
		}

		@Override
		public void stop() {
			this.observation.stop();
		}

	}

}

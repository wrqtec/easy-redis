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
package io.github.easyredis.core.spi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Resolution of instance-scoped SPI candidates, implementing the design §13 rule:
 * instance-specific candidates win, global candidates are the fallback, and more than one
 * candidate at the winning layer is a startup failure
 * ({@link EasyRedisErrorCode#CFG_AMBIGUOUS_SPI CFG_AMBIGUOUS_SPI}). Collection SPIs
 * instead gather every candidate that applies to the instance, ordered by the caller.
 *
 * <p>
 * This class is Spring-free: the Boot adapters collect beans (unqualified beans as
 * global, {@code @EasyRedisInstance("name")} beans as instance-specific) and pass them
 * here.
 *
 * @author Easy Redis contributors
 */
public final class InstanceSpi {

	private InstanceSpi() {
	}

	/**
	 * Resolve a singleton SPI for one instance.
	 * @param <T> the SPI type
	 * @param spiType the SPI contract, used in error messages
	 * @param instanceName the instance being resolved
	 * @param globalCandidates unqualified candidates
	 * @param instanceCandidates candidates qualified for this instance only (already
	 * filtered by the caller or via {@link #forInstance forInstance})
	 * @param builtInDefault framework-provided default used when no candidate exists, or
	 * {@code null} when the SPI is optional
	 * @return the winning candidate, the built-in default, or {@code null}
	 * @throws EasyRedisConfigurationException when the winning layer is ambiguous
	 */
	public static <T> T resolveSingleton(Class<T> spiType, String instanceName, List<T> globalCandidates,
			List<T> instanceCandidates, T builtInDefault) {
		if (instanceCandidates != null && !instanceCandidates.isEmpty()) {
			return single(spiType, instanceName, instanceCandidates, "instance-specific");
		}
		if (globalCandidates != null && !globalCandidates.isEmpty()) {
			return single(spiType, instanceName, globalCandidates, "global");
		}
		return builtInDefault;
	}

	private static <T> T single(Class<T> spiType, String instanceName, List<T> candidates, String layer) {
		if (candidates.size() > 1) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_AMBIGUOUS_SPI,
					"Multiple " + layer + " candidates (" + candidates.size() + ") implement " + spiType.getName()
							+ " for instance '" + instanceName + "' — keep exactly one candidate at the winning layer");
		}
		return candidates.get(0);
	}

	/**
	 * Filter a candidate map (instance name to candidates) down to the candidates
	 * declared for one instance. Unknown instance names in the map must be rejected by
	 * the caller against the registry before this method is used.
	 * @param <T> the SPI type
	 * @param byInstance candidates keyed by instance name
	 * @param instanceName the instance being resolved
	 * @return immutable list of candidates for the instance, possibly empty
	 */
	public static <T> List<T> forInstance(Map<String, List<T>> byInstance, String instanceName) {
		if (byInstance == null) {
			return Collections.emptyList();
		}
		List<T> candidates = byInstance.get(instanceName);
		return (candidates != null) ? Collections.unmodifiableList(candidates) : Collections.<T>emptyList();
	}

	/**
	 * Collect a collection-type SPI for one instance: global candidates plus
	 * instance-specific candidates, never suppressing either side. Ordering across the
	 * two lists is the caller's responsibility (the Boot adapter applies {@code @Order}).
	 * @param <T> the SPI type
	 * @param globalCandidates unqualified candidates
	 * @param instanceCandidates candidates qualified for this instance
	 * @return immutable combined list
	 */
	public static <T> List<T> collectAll(List<T> globalCandidates, List<T> instanceCandidates) {
		List<T> all = new ArrayList<>();
		if (globalCandidates != null) {
			all.addAll(globalCandidates);
		}
		if (instanceCandidates != null) {
			all.addAll(instanceCandidates);
		}
		return Collections.unmodifiableList(all);
	}

}

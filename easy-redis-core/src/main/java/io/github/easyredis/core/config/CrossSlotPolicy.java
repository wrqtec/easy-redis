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
package io.github.easyredis.core.config;

/**
 * Cross-slot policy for multi-key commands in Cluster mode (design section 8.4).
 *
 * @author Easy Redis contributors
 */
public enum CrossSlotPolicy {

	/**
	 * Fail fast with {@code CrossSlotException} when a multi-key command spans slots (or
	 * has no hash tag). The default: silent partial execution is never allowed.
	 */
	STRICT("strict"),

	/**
	 * Server-side fan-out for the explicit read-only whitelist only ({@code MGET},
	 * {@code EXISTS}, {@code DEL}-style batch reads), preserving argument order. Writes
	 * still fail fast; explicit cross-slot write APIs are the only escape hatch and are
	 * never atomic.
	 */
	AUTO("auto");

	private final String propertyId;

	CrossSlotPolicy(String propertyId) {
		this.propertyId = propertyId;
	}

	/**
	 * Return the value used in property files.
	 * @return the property id
	 */
	public String propertyId() {
		return this.propertyId;
	}

	/**
	 * Resolve a property value, {@code null} or blank means {@link #STRICT STRICT}.
	 * @param value the configured value
	 * @return the policy
	 */
	public static CrossSlotPolicy fromProperty(String value) {
		if (value == null || value.trim().isEmpty()) {
			return STRICT;
		}
		for (CrossSlotPolicy policy : values()) {
			if (policy.propertyId.equalsIgnoreCase(value.trim())) {
				return policy;
			}
		}
		throw new IllegalArgumentException("unknown cross-slot policy '" + value + "'");
	}

}

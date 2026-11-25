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

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Raised in Cluster mode when the keys of one operation map to more than one slot and the
 * strict cross-slot policy rejects the operation. Slot numbers are diagnostics only; key
 * material is never included.
 *
 * @author Easy Redis contributors
 */
public class CrossSlotException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	private final Set<Integer> slots;

	/**
	 * Create a cross-slot exception.
	 * @param instanceName the instance at fault
	 * @param slots the distinct slots involved
	 * @param keyCount the number of keys involved
	 */
	public CrossSlotException(String instanceName, Collection<Integer> slots, int keyCount) {
		super(EasyRedisErrorCode.CROSS_SLOT, instanceName, "Operation spans " + slots.size() + " cluster slots " + slots
				+ " with " + keyCount + " keys; use hash tags or the explicit non-atomic multi-key API", null);
		this.slots = Collections.unmodifiableSet(new LinkedHashSet<>(slots));
	}

	/**
	 * Return the distinct slots involved.
	 * @return immutable slot set
	 */
	public Set<Integer> getSlots() {
		return this.slots;
	}

}

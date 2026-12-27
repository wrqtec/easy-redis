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
package org.springframework.cloud.context.environment;

import java.util.Collections;
import java.util.Set;

import org.springframework.context.ApplicationEvent;

/**
 * Test-only Spring Cloud event signature used to verify the optional event bridge.
 */
@SuppressWarnings("serial")
public class EnvironmentChangeEvent extends ApplicationEvent {

	public EnvironmentChangeEvent(Set<String> keys) {
		super(keys);
	}

	@SuppressWarnings("unchecked")
	public Set<String> getKeys() {
		return Collections.unmodifiableSet((Set<String>) getSource());
	}

}

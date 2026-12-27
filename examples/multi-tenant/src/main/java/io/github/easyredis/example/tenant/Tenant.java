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
package io.github.easyredis.example.tenant;

import java.util.Arrays;
import java.util.Optional;

/**
 * Fixed tenant catalog. Tenant identifiers never become SQL fragments.
 *
 * @author Easy Redis contributors
 */
public enum Tenant {

	ALPHA("alpha"), BETA("beta");

	private final String id;

	Tenant(String id) {
		this.id = id;
	}

	public String id() {
		return this.id;
	}

	public String redisPrefix() {
		return "tenant:" + this.id + ":";
	}

	public static Optional<Tenant> fromId(String id) {
		return Arrays.stream(values()).filter((tenant) -> tenant.id.equals(id)).findFirst();
	}

}

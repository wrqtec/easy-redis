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
package io.github.easyredis.core.script;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.easyredis.core.exception.ScriptNotRegisteredException;

/**
 * Registry of reviewed Lua scripts for one instance. Registration is idempotent for an
 * identical {@code (name, source)} pair and fails fast when a name is re-registered with
 * different source, so a deployed script can never silently change underneath its
 * callers.
 *
 * @since 1.0.0
 */
public final class ScriptManager {

	private final String instanceName;

	private final Map<String, LuaScript> scripts = new ConcurrentHashMap<>();

	/**
	 * Create a registry.
	 * @param instanceName the owning instance name, used in exception messages
	 */
	public ScriptManager(String instanceName) {
		this.instanceName = instanceName;
	}

	/**
	 * Register a script. Registering the same name with the same source is a no-op;
	 * registering the same name with different source is rejected.
	 * @param script the script
	 * @throws IllegalStateException when the name is already bound to different source
	 */
	public void register(LuaScript script) {
		if (script == null) {
			throw new IllegalArgumentException("script must not be null");
		}
		this.scripts.merge(script.getName(), script, (existing, replacement) -> {
			if (!existing.getSha1().equals(replacement.getSha1())) {
				throw new IllegalStateException("script '" + existing.getName()
						+ "' is already registered with different source; refusing to replace it");
			}
			return existing;
		});
	}

	/**
	 * Resolve a registered script.
	 * @param name the script name
	 * @return the script
	 * @throws ScriptNotRegisteredException when the name is unknown
	 */
	public LuaScript require(String name) {
		LuaScript script = this.scripts.get(name);
		if (script == null) {
			throw new ScriptNotRegisteredException(this.instanceName, name);
		}
		return script;
	}

	/**
	 * Whether a script is registered.
	 * @param name the script name
	 * @return {@code true} when registered
	 */
	public boolean isRegistered(String name) {
		return this.scripts.containsKey(name);
	}

	/**
	 * The registered script names in registration order snapshot.
	 * @return immutable set of names
	 */
	public Set<String> registeredScripts() {
		return Collections.unmodifiableSet(new LinkedHashSet<>(this.scripts.keySet()));
	}

}

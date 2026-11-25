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
 * Script execution settings for one instance. Arbitrary inline {@code EVAL} is disabled
 * by default: only scripts pre-registered with the instance's {@code ScriptManager} may
 * run, so that every script reaching Redis has been reviewed and is governed as code.
 *
 * @since 1.0.0
 */
public final class ScriptingSettings {

	private static final ScriptingSettings DEFAULTS = new ScriptingSettings(false);

	private final boolean allowArbitraryEval;

	private ScriptingSettings(boolean allowArbitraryEval) {
		this.allowArbitraryEval = allowArbitraryEval;
	}

	/**
	 * Return the default settings: arbitrary {@code EVAL} disabled.
	 * @return shared default instance
	 */
	public static ScriptingSettings defaults() {
		return DEFAULTS;
	}

	/**
	 * Create settings.
	 * @param allowArbitraryEval whether inline {@code EVAL} with unreviewed source is
	 * allowed; keep {@code false} in production
	 * @return immutable settings
	 */
	public static ScriptingSettings of(boolean allowArbitraryEval) {
		return new ScriptingSettings(allowArbitraryEval);
	}

	/**
	 * Whether arbitrary inline {@code EVAL} is allowed.
	 * @return {@code true} when enabled (explicit opt-in)
	 */
	public boolean isAllowArbitraryEval() {
		return this.allowArbitraryEval;
	}

}

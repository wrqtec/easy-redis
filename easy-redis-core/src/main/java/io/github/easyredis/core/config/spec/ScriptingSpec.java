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
package io.github.easyredis.core.config.spec;

/**
 * Binding DTO for script execution properties. This is a binding DTO, not the runtime
 * model — {@code null} falls back to
 * {@link io.github.easyredis.core.config.ScriptingSettings#defaults() defaults}.
 *
 * @author Easy Redis contributors
 */
public class ScriptingSpec {

	/**
	 * Whether arbitrary inline {@code EVAL} is allowed; keep disabled in production.
	 */
	private Boolean allowArbitraryEval;

	/**
	 * @return whether arbitrary eval is allowed, or {@code null} for disabled
	 */
	public Boolean getAllowArbitraryEval() {
		return this.allowArbitraryEval;
	}

	/**
	 * @param allowArbitraryEval whether arbitrary eval is allowed
	 */
	public void setAllowArbitraryEval(Boolean allowArbitraryEval) {
		this.allowArbitraryEval = allowArbitraryEval;
	}

}

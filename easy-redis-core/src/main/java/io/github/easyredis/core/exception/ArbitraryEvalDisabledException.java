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

/**
 * Thrown when an inline {@code EVAL} is requested while
 * {@code ScriptingSettings#isAllowArbitraryEval()} is {@code false} (the default). Only
 * pre-registered, reviewed scripts may execute unless arbitrary evaluation is explicitly
 * enabled. The call was not executed.
 *
 * @since 1.0.0
 */
public class ArbitraryEvalDisabledException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param instanceName the owning instance
	 */
	public ArbitraryEvalDisabledException(String instanceName) {
		super(EasyRedisErrorCode.ARBITRARY_EVAL_DISABLED, instanceName,
				"arbitrary EVAL is disabled; register the script with the ScriptManager or enable "
						+ "easy.redis.<instance>.scripting.allow-arbitrary-eval",
				null);
	}

}

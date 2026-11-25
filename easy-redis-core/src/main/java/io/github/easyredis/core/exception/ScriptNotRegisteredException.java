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
 * Thrown when a script is executed by name that has not been registered with the
 * instance's {@code ScriptManager}. The call was not executed; register the script first.
 *
 * @since 1.0.0
 */
public class ScriptNotRegisteredException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param instanceName the owning instance
	 * @param scriptName the missing script name
	 */
	public ScriptNotRegisteredException(String instanceName, String scriptName) {
		super(EasyRedisErrorCode.SCRIPT_NOT_REGISTERED, instanceName, "script '" + scriptName + "' is not registered",
				null);
	}

}

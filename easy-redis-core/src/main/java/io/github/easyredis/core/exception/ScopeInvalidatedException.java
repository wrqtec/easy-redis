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
 * A work scope or one of its tokens was used after admission ended: the scope was closed,
 * invalidated by a drain timeout, or the owning instance stopped accepting new work
 * during graceful shutdown. This is a permanent, not-executed failure — retrying the same
 * token can never succeed.
 *
 * @author Easy Redis contributors
 */
public class ScopeInvalidatedException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the exception.
	 * @param instanceName the owning instance, may be null
	 * @param message the detail
	 */
	public ScopeInvalidatedException(String instanceName, String message) {
		super(EasyRedisErrorCode.SCOPE_INVALIDATED, instanceName, message, null);
	}

}

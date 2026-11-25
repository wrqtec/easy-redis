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
 * A composite SCAN cursor pins a cluster topology epoch that no longer matches the
 * current topology, or that was already invalidated by an observed topology change.
 * Resuming or continuing would silently splice two generations of cursors, so the caller
 * must restart the scan with a fresh cursor.
 *
 * @author Easy Redis contributors
 */
public class StaleScanCursorException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	public StaleScanCursorException(String instanceName, String reason) {
		super(EasyRedisErrorCode.SCAN_CURSOR_STALE, instanceName, reason, null);
	}

}

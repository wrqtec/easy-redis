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
package io.github.easyredis.bloom;

/** Rebuild state, capacity or bounded-retirement failure. */
public class BloomRebuildException extends EasyRedisBloomException {

	private static final long serialVersionUID = 1L;

	public BloomRebuildException(String message) {
		super(BloomErrorCode.REBUILD_STATE, message);
	}

	public BloomRebuildException(String message, Throwable cause) {
		super(BloomErrorCode.REBUILD_STATE, message, cause);
	}

}

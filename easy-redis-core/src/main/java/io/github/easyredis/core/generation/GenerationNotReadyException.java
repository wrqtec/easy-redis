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
package io.github.easyredis.core.generation;

/** New generation did not pass topology/readiness validation. */
public final class GenerationNotReadyException extends EasyRedisGenerationException {

	private static final long serialVersionUID = 1L;

	public GenerationNotReadyException(String message) {
		super(GenerationErrorCode.NOT_READY, message);
	}

	public GenerationNotReadyException(String message, Throwable cause) {
		super(GenerationErrorCode.NOT_READY, message, cause);
	}

}

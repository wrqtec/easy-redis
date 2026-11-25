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
 * Raised when serialization or deserialization fails. Payload excerpts must never be
 * included in the message.
 *
 * @author Easy Redis contributors
 */
public class RedisSerializationException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create a serialization exception.
	 * @param errorCode a {@code SERIALIZATION_*} failure code
	 * @param message a sanitized message
	 * @param cause the serializer-level cause, may be {@code null}
	 */
	public RedisSerializationException(EasyRedisErrorCode errorCode, String message, Throwable cause) {
		super(errorCode, message, cause);
	}

}

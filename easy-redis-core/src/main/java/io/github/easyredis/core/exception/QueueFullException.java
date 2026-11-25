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
 * Raised when the per-instance in-flight permit or waiting-caller budget is exhausted and
 * the call is rejected fast instead of queueing unboundedly.
 *
 * @author Easy Redis contributors
 */
public class QueueFullException extends EasyRedisException {

	private static final long serialVersionUID = 1L;

	/**
	 * Create a queue-full exception.
	 * @param instanceName the saturated instance
	 * @param message a sanitized message including the configured budget
	 */
	public QueueFullException(String instanceName, String message) {
		super(EasyRedisErrorCode.BACKPRESSURE_QUEUE_FULL, instanceName, message, null);
	}

}
